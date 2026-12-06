package cc.ioctl.tmoe.rtti.deobf;

import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.FieldReference;

import java.util.List;

/** Interaction selectors based on retained TL fields, Bundle keys, and Android descriptors. */
public final class InteractionHookSymbols {
    private InteractionHookSymbols() {}

    public static Method command(HostDexIndex index) {
        return index.uniqueMethodInClass("Lorg/telegram/ui/Components/ChatActivityEnterView;",
                m -> m.getReturnType().equals("V") && m.getParameterTypes().size() == 4
                        && m.getParameterTypes().subList(1, 4).equals(
                        List.of("Ljava/lang/String;", "Z", "Z"))
                        && HostDexIndex.hasString(m, "^/[a-zA-Z@\\d_]{1,255}(\\s|$)"));
    }

    public static List<Method> spoilers(HostDexIndex index) {
        Method text = index.uniqueHostMethod(m -> {
            List<? extends CharSequence> p = m.getParameterTypes();
            if (!AccessFlags.STATIC.isSet(m.getAccessFlags())
                    || !m.getReturnType().equals("V") || p.size() != 8) return false;
            return p.get(0).equals("Landroid/view/View;")
                    && p.get(1).equals("Landroid/text/Layout;")
                    && p.get(2).equals("I") && p.get(3).equals("I")
                    && p.get(4).equals("Landroid/text/Spanned;")
                    && p.get(5).equals("Ljava/util/Stack;")
                    && (p.get(6).equals("Ljava/util/List;") || p.get(6).equals("Ljava/util/ArrayList;"))
                    && p.get(7).equals("Ljava/util/ArrayList;")
                    && HostDexIndex.references(m, r -> r.toString().equals(
                    "Landroid/text/Spanned;->getSpans(IILjava/lang/Class;)[Ljava/lang/Object;"));
        });
        Method media = index.uniqueHostMethodWithField(
                "Lorg/telegram/tgnet/TLRPC$MessageMedia;", "spoiler", "Z",
                m -> HostDexIndex.isHostClass(m.getDefiningClass(), "Lorg/telegram/messenger/")
                        && m.getReturnType().equals("Z") && m.getParameterTypes().isEmpty());
        return List.of(text, media);
    }

    private static String chatClass(HostDexIndex index) {
        return index.uniqueHostMethodWithString("open menu msg_id=",
                m -> m.getReturnType().equals("Z")).getDefiningClass();
    }

    public static List<Method> copyWithoutForwarding(HostDexIndex index) {
        String chat = chatClass(index);
        Method noForwards = ContentHookSymbols.forwarding(index).get(3);
        Method selectedOption = index.uniqueMethodInClass(chat,
                m -> m.getReturnType().equals("V") && m.getParameterTypes().equals(List.of("I"))
                        && HostDexIndex.hasString(m, "tel:") && HostDexIndex.hasString(m, "onlySelect"));
        Method openForward = index.uniqueMethodInClass(chat,
                m -> m.getReturnType().equals("V") && m.getParameterTypes().equals(List.of("Z"))
                        && HostDexIndex.hasString(m, "onlySelect") && HostDexIndex.hasString(m, "hasPoll")
                        && HostDexIndex.hasString(m, "hasInvoice") && HostDexIndex.hasString(m, "canSelectTopics"));
        return List.of(noForwards, selectedOption, openForward);
    }

    public static final class Topics {
        public final String topicsClass, chatClass;
        public final Method present;
        public final FieldReference isTopic;

        private Topics(String topicsClass, String chatClass, Method present, FieldReference isTopic) {
            this.topicsClass = className(topicsClass);
            this.chatClass = className(chatClass);
            this.present = present;
            this.isTopic = isTopic;
        }
    }

    public static Topics topics(HostDexIndex index) {
        String chat = chatClass(index);
        String topics = index.uniqueHostMethodWithString("topics_end_reached_",
                m -> m.getName().equals("<init>")
                        && m.getParameterTypes().equals(List.of("Landroid/os/Bundle;"))
                        && HostDexIndex.hasString(m, "for_select")
                        && HostDexIndex.hasString(m, "forward_to")).getDefiningClass();
        String dialogs = index.uniqueHostMethodWithString("dialogsType",
                m -> m.getName().equals("onFragmentCreate")
                        && m.getReturnType().equals("Z") && m.getParameterTypes().isEmpty()
                        && HostDexIndex.hasString(m, "folderId")
                        && HostDexIndex.hasString(m, "onlySelect")).getDefiningClass();
        Method present = index.uniqueMethodInClass(dialogs,
                m -> m.getName().equals("presentFragment") && m.getReturnType().equals("Z")
                        && m.getParameterTypes().size() == 1);
        Method setThread = index.uniqueMethodInClass(chat,
                m -> m.getReturnType().equals("V") && m.getParameterTypes().equals(List.of(
                        "Ljava/util/ArrayList;", "Lorg/telegram/tgnet/TLRPC$Chat;", "I", "I", "I",
                        "Lorg/telegram/tgnet/TLRPC$TL_forumTopic;")));
        for (Instruction instruction : setThread.getImplementation().getInstructions()) {
            if (instruction.getOpcode() == Opcode.IPUT_BOOLEAN) {
                FieldReference field = (FieldReference) ((ReferenceInstruction) instruction).getReference();
                if (field.getDefiningClass().equals(chat)) {
                    return new Topics(topics, chat, present, field);
                }
            }
        }
        throw new IllegalStateException("Unable to resolve the topic flag in " + setThread);
    }

    private static String className(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }
}
