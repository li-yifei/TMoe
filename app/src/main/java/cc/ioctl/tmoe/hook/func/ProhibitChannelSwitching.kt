package cc.ioctl.tmoe.hook.func

import cc.ioctl.tmoe.base.annotation.FunctionHookEntry
import cc.ioctl.tmoe.hook.base.CommonDynamicHook
import cc.ioctl.tmoe.rtti.deobf.EmojiChannelResolver
import cc.ioctl.tmoe.rtti.deobf.HostSymbolCache
import com.github.kyuubiran.ezxhelper.utils.*

@FunctionHookEntry
object ProhibitChannelSwitching : CommonDynamicHook() {
    override fun initOnce(): Boolean = tryOrLogFalse {
        val cpd = loadClassOrNull("org.telegram.ui.ChatPullingDownDrawable")
        if (cpd == null) {
            // Resolve every target before installing the group of hooks.
            val methods = HostSymbolCache.resolveMethods("channel_switch", 3) { index ->
                val nextUnread = EmojiChannelResolver.nextUnreadChannel(index)
                listOf(nextUnread) + EmojiChannelResolver.channelDrawMethods(index, nextUnread)
            }
            methods.forEach { method ->
                method.hookBefore { if (isEnabled) it.result = null }
            }
            return@tryOrLogFalse
        }
        for (method in cpd.declaredMethods) {
            when (method.name) {
                "getNextUnreadDialog",
                "drawBottomPanel",
                "draw"->{
                    method.hookBefore {
                        if (isEnabled) it.result=null
                    }
                }
                "showBottomPanel"->{
                    method.hookBefore {
                        if (isEnabled) it.args[0]=false
                    }
                }
                "needDrawBottomPanel"->{
                    method.hookBefore {
                        if (isEnabled) it.result=false
                    }
                }
            }
        }



    }
}
