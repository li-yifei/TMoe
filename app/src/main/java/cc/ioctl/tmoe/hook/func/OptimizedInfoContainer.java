package cc.ioctl.tmoe.hook.func;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import cc.ioctl.tmoe.R;
import cc.ioctl.tmoe.hook.base.CommonDynamicHook;
import cc.ioctl.tmoe.lifecycle.Parasitics;
import cc.ioctl.tmoe.rtti.deobf.HostDexIndex;
import cc.ioctl.tmoe.rtti.deobf.HostSymbolCache;
import cc.ioctl.tmoe.rtti.deobf.InfoContainerSymbols;
import cc.ioctl.tmoe.util.HookUtils;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Keeps Telegram's own information screens and hides unavailable management actions. */
final class OptimizedInfoContainer {
    private final CommonDynamicHook hook;
    private final Method profileMenu, editCreate, editUpdate, usersCreate, bind, enabled;
    private final Field profileChat, editVisible, editChat, adminCell, blockCell, logCell;
    private final Field usersChat, adapterOwner, holderView;
    private final Field settingsSection;
    private final ArrayList<Field> hiddenRows = new ArrayList<>();
    private final Map<View, Integer> collapsedHeights = new WeakHashMap<>();

    static void install(CommonDynamicHook hook) throws Exception {
        new OptimizedInfoContainer(hook).install();
    }

    private OptimizedInfoContainer(CommonDynamicHook hook) throws Exception {
        this.hook = hook;
        Object[] resolved = HostSymbolCache.resolve("info_container", 19,
                index -> {
                    InfoContainerSymbols s = new InfoContainerSymbols(index);
                    return new String[]{
                            s.profileMenu.toString(),
                            s.editCreate.toString(),
                            s.editUpdate.toString(),
                            s.usersCreate.toString(),
                            s.bind.toString(),
                            s.enabled.toString(),
                            HostSymbolCache.fieldKey(s.profileChat),
                            HostSymbolCache.fieldKey(s.editVisible),
                            HostSymbolCache.fieldKey(s.editChat),
                            HostSymbolCache.fieldKey(s.adminCell),
                            HostSymbolCache.fieldKey(s.blockCell),
                            HostSymbolCache.fieldKey(s.logCell),
                            HostSymbolCache.fieldKey(s.usersChat),
                            HostSymbolCache.fieldKey(s.adapterOwner),
                            HostSymbolCache.fieldKey(s.holderView),
                            HostSymbolCache.fieldKey(s.settingsSection),
                            HostSymbolCache.fieldKey(s.hiddenRows.get(0)),
                            HostSymbolCache.fieldKey(s.hiddenRows.get(1)),
                            HostSymbolCache.fieldKey(s.hiddenRows.get(2))
                    };
                },
                d -> {
                    Object[] out = new Object[19];
                    for (int i = 0; i < 6; i++) out[i] = HostDexIndex.resolveDescriptor(d[i]);
                    for (int i = 6; i < 19; i++) out[i] = HostSymbolCache.resolveField(d[i]);
                    return out;
                });
        profileMenu = (Method) resolved[0];
        editCreate = (Method) resolved[1];
        editUpdate = (Method) resolved[2];
        usersCreate = (Method) resolved[3];
        bind = (Method) resolved[4];
        enabled = (Method) resolved[5];
        profileChat = (Field) resolved[6];
        editVisible = (Field) resolved[7];
        editChat = (Field) resolved[8];
        adminCell = (Field) resolved[9];
        blockCell = (Field) resolved[10];
        logCell = (Field) resolved[11];
        usersChat = (Field) resolved[12];
        adapterOwner = (Field) resolved[13];
        holderView = (Field) resolved[14];
        settingsSection = (Field) resolved[15];
        hiddenRows.add((Field) resolved[16]);
        hiddenRows.add((Field) resolved[17]);
        hiddenRows.add((Field) resolved[18]);
    }

    private static boolean hasAdminRights(Object chat) throws Exception {
        if (chat == null) return false;
        if (chat.getClass().getField("creator").getBoolean(chat)) return true;
        Object rights = chat.getClass().getField("admin_rights").get(chat);
        return rights != null && rights.getClass().getField("flags").getInt(rights) != 0;
    }

    private void install() throws Exception {
        HookUtils.hookAfterIfEnabled(hook, profileMenu, param -> {
            Object chat = profileChat.get(param.thisObject);
            if (chat == null || !(hasAdminRights(chat)
                    || chat.getClass().getField("megagroup").getBoolean(chat))) return;
            editVisible.setBoolean(param.thisObject, true);
            for (View view : views(param.thisObject)) {
                if (!Integer.valueOf(12).equals(view.getTag())) continue;
                Parasitics.injectModuleResources(view.getResources());
                view.setVisibility(View.VISIBLE);
                view.setAlpha(1f);
                view.getClass().getMethod("setIcon", int.class).invoke(view, R.drawable.ic_setting_hex_outline_24);
            }
        });
        HookUtils.hookAfterIfEnabled(hook, editCreate, param -> exposeInformation(param.thisObject));
        HookUtils.hookAfterIfEnabled(hook, editUpdate, param -> exposeInformation(param.thisObject));
        HookUtils.hookAfterIfEnabled(hook, usersCreate, param -> {
            Object chat = usersChat.get(param.thisObject);
            if (chat == null || hasAdminRights(chat)) return;
            Bundle args = (Bundle) param.thisObject.getClass().getMethod("getArguments").invoke(param.thisObject);
            int type = args.getInt("type");
            if (type == 0 || type == 3) {
                for (View view : views(param.thisObject)) {
                    if (Integer.valueOf(0).equals(view.getTag()) || Integer.valueOf(1).equals(view.getTag()))
                        view.setVisibility(View.GONE);
                }
            }
        });
        XposedBridge.hookMethod(bind, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                View view = (View) holderView.get(param.args[0]);
                Integer height = collapsedHeights.remove(view);
                if (height != null) {
                    ViewGroup.LayoutParams layout = view.getLayoutParams();
                    layout.height = height;
                    view.setLayoutParams(layout);
                    view.setVisibility(View.VISIBLE);
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                if (!hook.isEnabled()) return;
                Object fragment = adapterOwner.get(param.thisObject);
                Object chat = usersChat.get(fragment);
                if (chat == null || hasAdminRights(chat)) return;
                int position = (int) param.args[1];
                for (Field row : hiddenRows) {
                    if (row.getInt(fragment) != position) continue;
                    View view = (View) holderView.get(param.args[0]);
                    ViewGroup.LayoutParams layout = view.getLayoutParams();
                    collapsedHeights.put(view, layout.height);
                    layout.height = 0;
                    view.setLayoutParams(layout);
                    view.setVisibility(View.GONE);
                    break;
                }
            }
        });
        HookUtils.hookAfterIfEnabled(hook, enabled, param -> {
            if (collapsedHeights.containsKey((View) holderView.get(param.args[0]))) param.setResult(false);
        });
    }

    private void exposeInformation(Object fragment) throws Exception {
        Object chat = editChat.get(fragment);
        if (chat == null) return;
        View admin = (View) adminCell.get(fragment);
        if (admin == null) return;
        if (admin.getParent() instanceof ViewGroup) ((ViewGroup) admin.getParent()).setVisibility(View.VISIBLE);
        View section = (View) settingsSection.get(fragment);
        if (section != null) section.setVisibility(View.VISIBLE);
        View block = (View) blockCell.get(fragment);
        if (block != null) block.setVisibility(View.VISIBLE);
        if (hasAdminRights(chat)) return;
        View log = (View) logCell.get(fragment);
        if (log != null) {
            if (log.getParent() instanceof ViewGroup) ((ViewGroup) log.getParent()).removeView(log);
            logCell.set(fragment, null);
        }
        View value = (View) admin.getClass().getMethod("getValueTextView").invoke(admin);
        value.getClass().getMethod("setText", CharSequence.class).invoke(value, "**");
        value.setVisibility(View.VISIBLE);
    }

    private static ArrayList<View> views(Object fragment) throws IllegalAccessException {
        ArrayList<View> result = new ArrayList<>();
        for (Field field : fragment.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !View.class.isAssignableFrom(field.getType())) continue;
            field.setAccessible(true);
            Object value = field.get(fragment);
            if (value != null) result.add((View) value);
        }
        return result;
    }
}
