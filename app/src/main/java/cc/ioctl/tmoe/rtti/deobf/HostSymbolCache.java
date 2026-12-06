package cc.ioctl.tmoe.rtti.deobf;

import android.content.pm.ApplicationInfo;

import org.jf.dexlib2.iface.reference.FieldReference;
import org.jf.dexlib2.iface.reference.MethodReference;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import cc.ioctl.tmoe.BuildConfig;
import cc.ioctl.tmoe.util.HostInfo;
import cc.ioctl.tmoe.util.Initiator;
import cc.ioctl.tmoe.util.Utils;
import cc.ioctl.tmoe.util.config.ConfigManager;

/**
 * Persistent, host-APK-fingerprinted cache for structurally resolved DEX symbols.
 * On warm launches, hooks resolve directly via reflection without opening the host APK
 * or loading dexlib2. If reflection on a cached entry ever fails, the entry is evicted
 * and transparently recomputed from {@link HostDexIndex}.
 */
public final class HostSymbolCache {
    private static final int SCHEMA_VERSION = 1;
    private static final String KEY_PREFIX = "host_sym_v" + SCHEMA_VERSION + "_";

    public interface Store {
        String get(String key);
        void put(String key, String value);
        void remove(String key);
    }

    @FunctionalInterface
    public interface DescriptorSupplier {
        String[] compute(HostDexIndex index) throws Exception;
    }

    @FunctionalInterface
    public interface DescriptorBinder<T> {
        T bind(String[] descriptors) throws Exception;
    }

    @FunctionalInterface
    public interface IndexProvider {
        HostDexIndex get() throws IOException;
    }

    @FunctionalInterface
    public interface MethodSupplier {
        MethodReference compute(HostDexIndex index) throws Exception;
    }

    @FunctionalInterface
    public interface MethodsSupplier {
        List<? extends MethodReference> compute(HostDexIndex index) throws Exception;
    }

    @FunctionalInterface
    public interface SingleStringSupplier {
        String compute(HostDexIndex index) throws Exception;
    }

    private static final Store DEFAULT_STORE = new Store() {
        @Override
        public String get(String key) {
            try {
                return ConfigManager.getCache().getString(key);
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Override
        public void put(String key, String value) {
            try {
                ConfigManager.getCache().putString(key, value);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void remove(String key) {
            try {
                ConfigManager.getCache().remove(key);
            } catch (Throwable ignored) {
            }
        }
    };

    private static volatile String sCachedFingerprint;

    private HostSymbolCache() {}

    public static String getHostFingerprint() {
        String fp = sCachedFingerprint;
        if (fp != null) return fp;
        StringBuilder sb = new StringBuilder(128);
        sb.append(HostInfo.getPackageName())
                .append('|').append(HostInfo.getLongVersionCode())
                .append('|').append(BuildConfig.BUILD_UUID);
        ApplicationInfo info = HostInfo.getApplication().getApplicationInfo();
        appendFileStamp(sb, info.sourceDir);
        if (info.splitSourceDirs != null) {
            String[] splits = info.splitSourceDirs.clone();
            Arrays.sort(splits);
            for (String split : splits) {
                appendFileStamp(sb, split);
            }
        }
        fp = sb.toString();
        sCachedFingerprint = fp;
        return fp;
    }

    private static void appendFileStamp(StringBuilder sb, String path) {
        if (path == null) return;
        File f = new File(path);
        sb.append('|').append(path).append(':').append(f.lastModified()).append(':').append(f.length());
    }

    public static String fieldKey(FieldReference ref) {
        return ref.getDefiningClass() + "->" + ref.getName();
    }

    public static Field resolveField(String fieldKey) throws ReflectiveOperationException {
        int arrow = fieldKey.indexOf("->");
        if (arrow <= 0 || arrow + 2 >= fieldKey.length()) {
            throw new NoSuchFieldException("Malformed cached field key: " + fieldKey);
        }
        String classDescriptor = fieldKey.substring(0, arrow);
        String fieldName = fieldKey.substring(arrow + 2);
        Field field = Initiator.loadClass(classDescriptor).getDeclaredField(fieldName);
        field.setAccessible(true);
        return field;
    }

    public static <T> T resolve(String key, int expectedCount,
                                DescriptorSupplier supplier,
                                DescriptorBinder<T> binder) throws Exception {
        return resolve(DEFAULT_STORE, getHostFingerprint(), HostDexIndex::get,
                key, expectedCount, supplier, binder);
    }

    static <T> T resolve(Store store, String fingerprint, IndexProvider indexProvider,
                         String key, int expectedCount,
                         DescriptorSupplier supplier,
                         DescriptorBinder<T> binder) throws Exception {
        String storageKey = KEY_PREFIX + key;
        String raw = store.get(storageKey);
        if (raw != null) {
            String[] cached = decode(raw, fingerprint, expectedCount);
            if (cached != null) {
                try {
                    return binder.bind(cached);
                } catch (ReflectiveOperationException | IllegalArgumentException e) {
                    store.remove(storageKey);
                    try {
                        Utils.logw("HostSymbolCache invalidated stale entry " + key + ": " + e);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        String[] fresh = supplier.compute(indexProvider.get());
        if (fresh == null || fresh.length != expectedCount) {
            throw new IllegalStateException("Unexpected descriptor count for " + key
                    + ": expected " + expectedCount + ", got " + (fresh == null ? -1 : fresh.length));
        }
        T bound = binder.bind(fresh);
        String encoded = encode(fingerprint, fresh);
        if (encoded != null) {
            store.put(storageKey, encoded);
        }
        return bound;
    }

    public static Method resolveMethod(String key, MethodSupplier supplier) throws Exception {
        return resolve(key, 1,
                index -> new String[]{supplier.compute(index).toString()},
                d -> HostDexIndex.resolveDescriptor(d[0]));
    }

    public static List<Method> resolveMethods(String key, int count, MethodsSupplier supplier) throws Exception {
        return resolve(key, count,
                index -> {
                    List<? extends MethodReference> methods = supplier.compute(index);
                    String[] out = new String[methods.size()];
                    for (int i = 0; i < methods.size(); i++) out[i] = methods.get(i).toString();
                    return out;
                },
                d -> {
                    List<Method> out = new ArrayList<>(d.length);
                    for (String desc : d) out.add(HostDexIndex.resolveDescriptor(desc));
                    return out;
                });
    }

    public static Class<?> resolveClass(String key, SingleStringSupplier supplier) throws Exception {
        return resolve(key, 1,
                index -> new String[]{supplier.compute(index)},
                d -> Initiator.loadClass(d[0]));
    }

    public static String getCachedSingleString(String key) {
        String raw = DEFAULT_STORE.get(KEY_PREFIX + key);
        if (raw == null) return null;
        String[] parts = decode(raw, getHostFingerprint(), 1);
        return parts == null ? null : parts[0];
    }

    static String encode(String fingerprint, String[] descriptors) {
        if (fingerprint == null || fingerprint.indexOf('\n') >= 0) return null;
        StringBuilder sb = new StringBuilder(fingerprint.length() + descriptors.length * 48);
        sb.append(fingerprint);
        for (String d : descriptors) {
            if (d == null || d.indexOf('\n') >= 0) return null;
            sb.append('\n').append(d);
        }
        return sb.toString();
    }

    static String[] decode(String raw, String expectedFingerprint, int expectedCount) {
        String[] lines = raw.split("\n", -1);
        if (lines.length != expectedCount + 1) return null;
        if (!expectedFingerprint.equals(lines[0])) return null;
        String[] descriptors = new String[expectedCount];
        System.arraycopy(lines, 1, descriptors, 0, expectedCount);
        return descriptors;
    }
}
