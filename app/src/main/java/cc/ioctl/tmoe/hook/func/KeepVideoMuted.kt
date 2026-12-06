package cc.ioctl.tmoe.hook.func

import cc.ioctl.tmoe.base.annotation.FunctionHookEntry
import cc.ioctl.tmoe.hook.base.CommonDynamicHook
import cc.ioctl.tmoe.rtti.deobf.AdditionalUiHookSymbols
import cc.ioctl.tmoe.rtti.deobf.HostSymbolCache
import com.github.kyuubiran.ezxhelper.utils.hookBefore
import com.github.kyuubiran.ezxhelper.utils.loadClassOrNull

@FunctionHookEntry
object KeepVideoMuted : CommonDynamicHook() {
    override fun initOnce(): Boolean {
        val method = loadClassOrNull("org.telegram.ui.ChatActivity")?.declaredMethods
            ?.singleOrNull { it.name == "maybePlayVisibleVideo" && it.parameterTypes.isEmpty() }
            ?: HostSymbolCache.resolveMethod("keep_video_muted") { index ->
                AdditionalUiHookSymbols.maybePlayVisibleVideo(index)
            }
        method.hookBefore {
            if (!isEnabled) return@hookBefore
            it.result = false
        }
        return true
    }
}
