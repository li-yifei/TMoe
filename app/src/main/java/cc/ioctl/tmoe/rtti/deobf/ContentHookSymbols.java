package cc.ioctl.tmoe.rtti.deobf;

import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.iface.Method;

import java.util.Arrays;
import java.util.List;

/** Uses retained TL schema fields and method behavior to identify optimized content hooks. */
public final class ContentHookSymbols {
    private static final String MESSAGE = "Lorg/telegram/tgnet/TLRPC$Message;";
    private static final String CHAT = "Lorg/telegram/tgnet/TLRPC$Chat;";
    private static final String SECRET = "Lorg/telegram/tgnet/TLRPC$TL_message_secret;";
    private static final String TTL = "Lorg/telegram/tgnet/TLRPC$MessageMedia;->ttl_seconds:I";

    private ContentHookSymbols() {}

    public static Method shortNumber(HostDexIndex index) {
        return index.uniqueHostMethodWithString("K",
                m -> AccessFlags.STATIC.isSet(m.getAccessFlags())
                        && m.getReturnType().equals("Ljava/lang/String;")
                        && (m.getParameterTypes().equals(Arrays.asList("I", "[I"))
                            || m.getParameterTypes().equals(Arrays.asList("[I", "I")))
                        && HostDexIndex.hasString(m, "M"));
    }

    public static List<Method> forwarding(HostDexIndex index) {
        Method canForward = index.uniqueHostMethodWithType(SECRET,
                m -> HostDexIndex.isHostClass(m.getDefiningClass(), "Lorg/telegram/messenger/")
                        && isBoolean(m) && m.getParameterTypes().isEmpty()
                        && HostDexIndex.hasField(m, MESSAGE, "noforwards", "Z"));
        String owner = canForward.getDefiningClass();
        Method secretStatic = index.uniqueMethodInClass(owner,
                m -> isBoolean(m) && m.getParameterTypes().equals(List.of(MESSAGE))
                        && HostDexIndex.hasType(m, SECRET)
                        && HostDexIndex.hasField(m, "Lorg/telegram/tgnet/TLRPC$MessageMedia;", "ttl_seconds", "I")
                        && HostDexIndex.hasType(m, "Lorg/telegram/tgnet/TLRPC$TL_message;")
                        && !HostDexIndex.hasField(m, MESSAGE, "ttl", "I"));
        Method secretInstance = index.uniqueMethodInClass(owner,
                m -> isBoolean(m) && m.getParameterTypes().isEmpty()
                        && HostDexIndex.hasType(m, SECRET)
                        && HostDexIndex.hasField(m, "Lorg/telegram/tgnet/TLRPC$MessageMedia;", "ttl_seconds", "I")
                        && HostDexIndex.hasField(m, MESSAGE, "ttl", "I")
                        && !references(m, "Ljava/lang/Math;->max(II)I"));
        Method chatNoForward = index.uniqueHostMethodWithField(CHAT, "noforwards", "Z",
                m -> HostDexIndex.isHostClass(m.getDefiningClass(), "Lorg/telegram/messenger/")
                        && isBoolean(m) && m.getParameterTypes().equals(List.of(CHAT))
                        && HostDexIndex.hasField(m, CHAT, "migrated_to", "Lorg/telegram/tgnet/TLRPC$InputChannel;"));
        return List.of(canForward, secretStatic, secretInstance, chatNoForward);
    }

    private static boolean isBoolean(Method method) {
        return method.getReturnType().equals("Z");
    }

    private static boolean references(Method method, String descriptor) {
        return HostDexIndex.references(method, ref -> ref.toString().equals(descriptor));
    }
}
