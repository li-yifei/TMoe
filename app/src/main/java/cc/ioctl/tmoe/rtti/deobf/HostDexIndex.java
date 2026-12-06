package cc.ioctl.tmoe.rtti.deobf;

import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.ReferenceType;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.dexbacked.DexBackedMethod;
import org.jf.dexlib2.dexbacked.DexBuffer;
import org.jf.dexlib2.dexbacked.instruction.DexBackedInstruction;
import org.jf.dexlib2.dexbacked.reference.DexBackedFieldReference;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.DexFile;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.MethodImplementation;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.FieldReference;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.Reference;
import org.jf.dexlib2.iface.reference.StringReference;
import org.jf.dexlib2.iface.reference.TypeReference;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import cc.ioctl.tmoe.util.HostInfo;
import cc.ioctl.tmoe.util.Initiator;
import cc.ioctl.tmoe.util.dex.DexMethodDescriptor;

/** Structural lookup for optimized hosts. Ambiguous matches fail before a hook is installed. */
public final class HostDexIndex {
    private static WeakReference<HostDexIndex> cached = new WeakReference<>(null);
    private static HostDexIndex pinned = null;
    private static int pinCount = 0;

    private static final Map<DexBackedDexFile, DexSectionCache> SECTION_CACHES =
            Collections.synchronizedMap(new WeakHashMap<>());

    public final List<ClassDef> classes = new ArrayList<>();
    public final List<ClassDef> hostClasses = new ArrayList<>();
    private final Map<String, ClassDef> classesByType = new HashMap<>(24576);
    private Map<String, List<ClassDef>> classesBySuperclass = null;
    private final List<DexShard> shards = new ArrayList<>(4);

    private static final class DexShard {
        final DexBackedDexFile dexFile; // null if not DexBackedDexFile
        final List<ClassDef> classes = new ArrayList<>();
        final List<ClassDef> hostClasses = new ArrayList<>();

        DexShard(DexBackedDexFile dexFile) {
            this.dexFile = dexFile;
        }
    }

    private static final class DexSectionCache {
        final DexBackedDexFile dexFile;
        final Map<String, Integer> stringIndices = new ConcurrentHashMap<>();
        final Map<String, Integer> typeIndices = new ConcurrentHashMap<>();
        final Map<String, Integer> fieldIndices = new ConcurrentHashMap<>();

        DexSectionCache(DexBackedDexFile dexFile) {
            this.dexFile = dexFile;
        }

        int stringIndex(String value) {
            Integer idx = stringIndices.get(value);
            if (idx != null) return idx;
            int found = Collections.binarySearch(dexFile.getStringSection(), value);
            int res = found >= 0 ? found : -1;
            stringIndices.put(value, res);
            return res;
        }

        int typeIndex(String descriptor) {
            Integer idx = typeIndices.get(descriptor);
            if (idx != null) return idx;
            int found = Collections.binarySearch(dexFile.getTypeSection(), descriptor);
            int res = found >= 0 ? found : -1;
            typeIndices.put(descriptor, res);
            return res;
        }

        int fieldIndex(String definingClass, String name, String type) {
            String key = definingClass + "->" + name + ":" + type;
            Integer idx = fieldIndices.get(key);
            if (idx != null) return idx;
            // Fast negative checks: if class, name, or type isn't in this DEX, field cannot exist.
            if (typeIndex(definingClass) < 0 || stringIndex(name) < 0 || typeIndex(type) < 0) {
                fieldIndices.put(key, -1);
                return -1;
            }
            var fields = dexFile.getFieldSection();
            int lo = 0;
            int hi = fields.size() - 1;
            int res = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                DexBackedFieldReference f = fields.get(mid);
                int cmp = f.getDefiningClass().compareTo(definingClass);
                if (cmp == 0) cmp = f.getName().compareTo(name);
                if (cmp == 0) cmp = f.getType().compareTo(type);
                if (cmp < 0) {
                    lo = mid + 1;
                } else if (cmp > 0) {
                    hi = mid - 1;
                } else {
                    res = mid;
                    break;
                }
            }
            fieldIndices.put(key, res);
            return res;
        }
    }

    private static DexSectionCache sectionCache(DexBackedDexFile dexFile) {
        synchronized (SECTION_CACHES) {
            DexSectionCache cache = SECTION_CACHES.get(dexFile);
            if (cache == null) {
                cache = new DexSectionCache(dexFile);
                SECTION_CACHES.put(dexFile, cache);
            }
            return cache;
        }
    }

    private HostDexIndex() {}

    public static HostDexIndex open(File apk) throws IOException {
        HostDexIndex index = new HostDexIndex();
        index.add(apk);
        return index;
    }

    private void add(File apk) throws IOException {
        var container = DexFileFactory.loadDexContainer(apk, Opcodes.getDefault());
        for (String name : container.getDexEntryNames()) {
            DexFile dex = container.getEntry(name).getDexFile();
            DexBackedDexFile backed = dex instanceof DexBackedDexFile ? (DexBackedDexFile) dex : null;
            DexShard shard = new DexShard(backed);
            for (ClassDef cls : dex.getClasses()) {
                classes.add(cls);
                shard.classes.add(cls);
                String type = cls.getType();
                classesByType.put(type, cls);
                if (isHostOrRepackaged(type)) {
                    hostClasses.add(cls);
                    shard.hostClasses.add(cls);
                }
            }
            shards.add(shard);
        }
    }

    /**
     * Pins any lazily loaded HostDexIndex in memory for the duration of a startup batch,
     * then releases it so DEX buffers are not kept alive after initialization finishes.
     */
    public static AutoCloseable openScope() {
        synchronized (HostDexIndex.class) {
            pinCount++;
            if (pinned == null) {
                pinned = cached.get();
            }
        }
        return new AutoCloseable() {
            private boolean closed = false;

            @Override
            public void close() {
                synchronized (HostDexIndex.class) {
                    if (closed) return;
                    closed = true;
                    if (--pinCount <= 0) {
                        pinCount = 0;
                        pinned = null;
                        cached = new WeakReference<>(null);
                    }
                }
            }
        };
    }

    public static synchronized HostDexIndex get() throws IOException {
        HostDexIndex index = pinned != null ? pinned : cached.get();
        if (index == null) {
            var info = HostInfo.getApplication().getApplicationInfo();
            index = open(new File(info.sourceDir));
            if (info.splitSourceDirs != null) {
                for (String split : info.splitSourceDirs) index.add(new File(split));
            }
            cached = new WeakReference<>(index);
            if (pinCount > 0) {
                pinned = index;
            }
        }
        return index;
    }

    /**
     * True for classes in the expected Telegram package OR flattened by R8 {@code -repackageclasses ''}
     * into the default package (descriptors without '/').
     */
    public static boolean isHostClass(String descriptor, String originalPackagePrefix) {
        return descriptor.startsWith(originalPackagePrefix) || descriptor.indexOf('/') < 0;
    }

    public static boolean isHostOrRepackaged(String descriptor) {
        return descriptor.indexOf('/') < 0 || descriptor.startsWith("Lorg/telegram/");
    }

    public ClassDef classByType(String type) {
        return classesByType.get(type);
    }

    public synchronized List<ClassDef> classesWithSuperclass(String superclass) {
        if (classesBySuperclass == null) {
            Map<String, List<ClassDef>> map = new HashMap<>(4096);
            for (ClassDef cls : hostClasses) {
                String superType = cls.getSuperclass();
                if (superType != null) {
                    map.computeIfAbsent(superType, k -> new ArrayList<>()).add(cls);
                }
            }
            classesBySuperclass = map;
        }
        List<ClassDef> list = classesBySuperclass.get(superclass);
        return list == null ? Collections.emptyList() : list;
    }

    public List<Method> findMethods(Predicate<Method> predicate) {
        List<Method> result = new ArrayList<>();
        for (ClassDef cls : classes) {
            for (Method method : cls.getMethods()) {
                if (predicate.test(method)) result.add(method);
            }
        }
        return result;
    }

    public Method uniqueMethod(Predicate<Method> predicate) {
        return unique(findMethods(predicate));
    }

    public List<Method> findHostMethods(Predicate<Method> predicate) {
        List<Method> result = new ArrayList<>();
        for (ClassDef cls : hostClasses) {
            for (Method method : cls.getMethods()) {
                if (predicate.test(method)) result.add(method);
            }
        }
        return result;
    }

    public Method uniqueHostMethod(Predicate<Method> predicate) {
        return unique(findHostMethods(predicate));
    }

    public List<Method> findMethodsInClass(String definingClass, Predicate<Method> predicate) {
        ClassDef cls = classesByType.get(definingClass);
        if (cls == null) return Collections.emptyList();
        List<Method> result = new ArrayList<>();
        for (Method method : cls.getMethods()) {
            if (predicate.test(method)) result.add(method);
        }
        return result;
    }

    public Method uniqueMethodInClass(String definingClass, Predicate<Method> predicate) {
        return unique(findMethodsInClass(definingClass, predicate));
    }

    /**
     * Searches only host/repackaged classes in DEX shards whose string pool actually contains
     * {@code anchorString}, checking cheap metadata predicate before decoding bytecode.
     */
    public List<Method> findHostMethodsWithString(String anchorString, Predicate<Method> metadataFilter) {
        List<Method> result = new ArrayList<>();
        for (DexShard shard : shards) {
            if (shard.dexFile != null) {
                int strIdx = sectionCache(shard.dexFile).stringIndex(anchorString);
                if (strIdx < 0) continue;
                DexBuffer buf = shard.dexFile.getDataBuffer();
                for (ClassDef cls : shard.hostClasses) {
                    for (Method method : cls.getMethods()) {
                        if (metadataFilter.test(method) && hasStringIndex(method, buf, strIdx)) {
                            result.add(method);
                        }
                    }
                }
            } else {
                for (ClassDef cls : shard.hostClasses) {
                    for (Method method : cls.getMethods()) {
                        if (metadataFilter.test(method) && hasString(method, anchorString)) {
                            result.add(method);
                        }
                    }
                }
            }
        }
        return result;
    }

    public Method uniqueHostMethodWithString(String anchorString, Predicate<Method> metadataFilter) {
        return unique(findHostMethodsWithString(anchorString, metadataFilter));
    }

    /**
     * Searches only host/repackaged classes in DEX shards whose type pool actually contains
     * {@code anchorTypeDescriptor}, checking cheap metadata predicate before scanning bytecode.
     */
    public List<Method> findHostMethodsWithType(String anchorTypeDescriptor, Predicate<Method> metadataFilter) {
        List<Method> result = new ArrayList<>();
        for (DexShard shard : shards) {
            if (shard.dexFile != null) {
                int typeIdx = sectionCache(shard.dexFile).typeIndex(anchorTypeDescriptor);
                if (typeIdx < 0) continue;
                DexBuffer buf = shard.dexFile.getDataBuffer();
                for (ClassDef cls : shard.hostClasses) {
                    for (Method method : cls.getMethods()) {
                        if (metadataFilter.test(method) && hasTypeIndex(method, buf, typeIdx)) {
                            result.add(method);
                        }
                    }
                }
            } else {
                for (ClassDef cls : shard.hostClasses) {
                    for (Method method : cls.getMethods()) {
                        if (metadataFilter.test(method) && hasType(method, anchorTypeDescriptor)) {
                            result.add(method);
                        }
                    }
                }
            }
        }
        return result;
    }

    public Method uniqueHostMethodWithType(String anchorTypeDescriptor, Predicate<Method> metadataFilter) {
        return unique(findHostMethodsWithType(anchorTypeDescriptor, metadataFilter));
    }

    /**
     * Searches only host/repackaged classes in DEX shards whose field pool actually contains
     * the specified field, checking cheap metadata predicate before scanning bytecode.
     */
    public List<Method> findHostMethodsWithField(String declaringClass, String name, String type,
                                                 Predicate<Method> metadataFilter) {
        List<Method> result = new ArrayList<>();
        for (DexShard shard : shards) {
            if (shard.dexFile != null) {
                int fieldIdx = sectionCache(shard.dexFile).fieldIndex(declaringClass, name, type);
                if (fieldIdx < 0) continue;
                DexBuffer buf = shard.dexFile.getDataBuffer();
                for (ClassDef cls : shard.hostClasses) {
                    for (Method method : cls.getMethods()) {
                        if (metadataFilter.test(method) && hasFieldIndex(method, buf, fieldIdx)) {
                            result.add(method);
                        }
                    }
                }
            } else {
                for (ClassDef cls : shard.hostClasses) {
                    for (Method method : cls.getMethods()) {
                        if (metadataFilter.test(method) && hasField(method, declaringClass, name, type)) {
                            result.add(method);
                        }
                    }
                }
            }
        }
        return result;
    }

    public Method uniqueHostMethodWithField(String declaringClass, String name, String type,
                                            Predicate<Method> metadataFilter) {
        return unique(findHostMethodsWithField(declaringClass, name, type, metadataFilter));
    }

    public static <T> T unique(List<T> matches) {
        if (matches.size() != 1) {
            throw new IllegalStateException("Expected one host symbol, found " + matches.size()
                    + ": " + matches);
        }
        return matches.get(0);
    }

    public static boolean references(Method method, Predicate<Reference> predicate) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        for (Instruction instruction : impl.getInstructions()) {
            if (instruction instanceof ReferenceInstruction
                    && predicate.test(((ReferenceInstruction) instruction).getReference())) return true;
        }
        return false;
    }

    public static boolean hasString(Method method, String value) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        if (method instanceof DexBackedMethod) {
            DexBackedDexFile dexFile = ((DexBackedMethod) method).dexFile;
            int targetIdx = sectionCache(dexFile).stringIndex(value);
            if (targetIdx < 0) return false;
            return hasStringIndex(method, dexFile.getDataBuffer(), targetIdx);
        }
        for (Instruction instruction : impl.getInstructions()) {
            if (instruction instanceof ReferenceInstruction) {
                Reference ref = ((ReferenceInstruction) instruction).getReference();
                if (ref instanceof StringReference && ((StringReference) ref).getString().equals(value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasStringIndex(Method method, DexBuffer buf, int targetIdx) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        for (Instruction instruction : impl.getInstructions()) {
            Opcode op = instruction.getOpcode();
            if (op == Opcode.CONST_STRING) {
                int idx = buf.readUshort(((DexBackedInstruction) instruction).instructionStart + 2);
                if (idx == targetIdx) return true;
            } else if (op == Opcode.CONST_STRING_JUMBO) {
                int idx = buf.readSmallUint(((DexBackedInstruction) instruction).instructionStart + 2);
                if (idx == targetIdx) return true;
            }
        }
        return false;
    }

    public static boolean hasType(Method method, String typeDescriptor) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        if (method instanceof DexBackedMethod) {
            DexBackedDexFile dexFile = ((DexBackedMethod) method).dexFile;
            int targetIdx = sectionCache(dexFile).typeIndex(typeDescriptor);
            if (targetIdx < 0) return false;
            return hasTypeIndex(method, dexFile.getDataBuffer(), targetIdx);
        }
        for (Instruction instruction : impl.getInstructions()) {
            if (instruction instanceof ReferenceInstruction) {
                Reference ref = ((ReferenceInstruction) instruction).getReference();
                if (ref instanceof TypeReference && ((TypeReference) ref).getType().equals(typeDescriptor)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasTypeIndex(Method method, DexBuffer buf, int targetIdx) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        for (Instruction instruction : impl.getInstructions()) {
            Opcode op = instruction.getOpcode();
            if (op.referenceType == ReferenceType.TYPE) {
                int idx = buf.readUshort(((DexBackedInstruction) instruction).instructionStart + 2);
                if (idx == targetIdx) return true;
            }
        }
        return false;
    }

    public static boolean hasField(Method method, String declaringClass, String name, String type) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        if (method instanceof DexBackedMethod) {
            DexBackedDexFile dexFile = ((DexBackedMethod) method).dexFile;
            int targetIdx = sectionCache(dexFile).fieldIndex(declaringClass, name, type);
            if (targetIdx < 0) return false;
            return hasFieldIndex(method, dexFile.getDataBuffer(), targetIdx);
        }
        for (Instruction instruction : impl.getInstructions()) {
            if (instruction.getOpcode().referenceType == ReferenceType.FIELD
                    && instruction instanceof ReferenceInstruction) {
                FieldReference ref = (FieldReference) ((ReferenceInstruction) instruction).getReference();
                if (ref.getDefiningClass().equals(declaringClass)
                        && ref.getName().equals(name)
                        && ref.getType().equals(type)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasFieldIndex(Method method, DexBuffer buf, int targetIdx) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return false;
        for (Instruction instruction : impl.getInstructions()) {
            if (instruction.getOpcode().referenceType == ReferenceType.FIELD) {
                int idx = buf.readUshort(((DexBackedInstruction) instruction).instructionStart + 2);
                if (idx == targetIdx) return true;
            }
        }
        return false;
    }

    public static java.lang.reflect.Method resolve(MethodReference method)
            throws ReflectiveOperationException {
        return resolveDescriptor(method.toString());
    }

    public static java.lang.reflect.Method resolveDescriptor(String descriptor)
            throws ReflectiveOperationException {
        java.lang.reflect.Method resolved = new DexMethodDescriptor(descriptor)
                .getMethodInstance(Initiator.getHostClassLoader());
        resolved.setAccessible(true);
        return resolved;
    }
}
