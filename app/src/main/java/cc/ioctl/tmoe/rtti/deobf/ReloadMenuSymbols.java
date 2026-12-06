package cc.ioctl.tmoe.rtti.deobf;

import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.reference.MethodReference;
import java.util.List;

/** Uses the host's date-loading action so topic IDs and request bookkeeping stay host-owned. */
public final class ReloadMenuSymbols {
    public final Method createView, jumpToDate, addSubItem, closeSubMenu;

    public ReloadMenuSymbols(HostDexIndex index) {
        Method menu = index.uniqueHostMethodWithString("open menu msg_id=",
                m -> m.getReturnType().equals("Z"));
        String chat = menu.getDefiningClass();
        createView = index.uniqueMethodInClass(chat,
                m -> m.getName().equals("createView")
                        && m.getParameterTypes().equals(List.of("Landroid/content/Context;")));
        jumpToDate = index.uniqueMethodInClass(chat,
                m -> m.getReturnType().equals("V") && m.getParameterTypes().equals(List.of("I"))
                        && HostDexIndex.hasField(m, "Lorg/telegram/tgnet/TLRPC$Message;", "date", "I")
                        && HostDexIndex.references(m, r -> r instanceof MethodReference
                            && ((MethodReference) r).getReturnType().equals("V")
                            && ((MethodReference) r).getParameterTypes().equals(List.of(
                                    "J", "J", "Z", "I", "I", "I", "Z", "I", "I", "I", "I", "J", "I", "I", "Z"))));
        Method popup = index.uniqueHostMethod(m -> m.getName().equals("getPopupLayout")
                && m.getReturnType().equals(
                        "Lorg/telegram/ui/ActionBar/ActionBarPopupWindow$ActionBarPopupWindowLayout;"));
        String item = popup.getDefiningClass();
        addSubItem = index.uniqueMethodInClass(item, m -> {
            List<? extends CharSequence> p = m.getParameterTypes();
            if (!p.equals(List.of("I", "I", "Ljava/lang/CharSequence;"))
                    && !p.equals(List.of("I", "I", "Ljava/lang/String;"))) return false;
            ClassDef ret = index.classByType(m.getReturnType());
            return ret != null && "Landroid/widget/FrameLayout;".equals(ret.getSuperclass());
        });
        closeSubMenu = index.uniqueMethodInClass(item,
                m -> m.getReturnType().equals("V") && m.getParameterTypes().isEmpty()
                        && HostDexIndex.references(m, r -> r instanceof MethodReference
                            && ((MethodReference) r).getName().equals("getShownSubMenuOverlay"))
                        && HostDexIndex.references(m, r -> r instanceof MethodReference
                            && ((MethodReference) r).getName().equals("dismiss")));
    }
}
