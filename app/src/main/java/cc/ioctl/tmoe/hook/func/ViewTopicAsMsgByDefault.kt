package cc.ioctl.tmoe.hook.func

import android.os.Bundle
import cc.ioctl.tmoe.base.annotation.FunctionHookEntry
import cc.ioctl.tmoe.hook.base.CommonDynamicHook
import cc.ioctl.tmoe.util.HookUtils
import cc.ioctl.tmoe.util.Initiator
import cc.ioctl.tmoe.rtti.deobf.HostDexIndex
import cc.ioctl.tmoe.rtti.deobf.HostSymbolCache
import cc.ioctl.tmoe.rtti.deobf.InteractionHookSymbols

@FunctionHookEntry
object ViewTopicAsMsgByDefault : CommonDynamicHook() {

    override fun initOnce(): Boolean {
        val kTopicsFragment: Class<*>
        val kChatActivity: Class<*>
        val presentFragment_DialogsActivity: java.lang.reflect.Method
        val isTopic_ChatActivity: java.lang.reflect.Field
        if (Initiator.load("org.telegram.ui.DialogsActivity") == null ||
            Initiator.load("org.telegram.ui.TopicsFragment") == null ||
            Initiator.load("org.telegram.ui.ChatActivity") == null) {
            val resolved = HostSymbolCache.resolve("topics", 4,
                { index ->
                    val s = InteractionHookSymbols.topics(index)
                    arrayOf(s.topicsClass, s.chatClass, s.present.toString(), s.isTopic.name)
                },
                { d ->
                    val topics = Initiator.loadClass(d[0])
                    val chat = Initiator.loadClass(d[1])
                    val present = HostDexIndex.resolveDescriptor(d[2])
                    val isTopic = chat.getDeclaredField(d[3]).apply { isAccessible = true }
                    arrayOf(topics, chat, present, isTopic)
                })
            kTopicsFragment = resolved[0] as Class<*>
            kChatActivity = resolved[1] as Class<*>
            presentFragment_DialogsActivity = resolved[2] as java.lang.reflect.Method
            isTopic_ChatActivity = resolved[3] as java.lang.reflect.Field
        } else {
            kTopicsFragment = Initiator.loadClass("org.telegram.ui.TopicsFragment")
            kChatActivity = Initiator.loadClass("org.telegram.ui.ChatActivity")
            presentFragment_DialogsActivity = Initiator.loadClass("org.telegram.ui.DialogsActivity").declaredMethods.single {
                it.name == "presentFragment" && it.parameterTypes.size == 1
            }
            isTopic_ChatActivity = kChatActivity.getDeclaredField("isTopic").apply {
                isAccessible = true
            }
        }
        val getArguments_BaseFragment = kTopicsFragment.getMethod("getArguments")
        HookUtils.hookBeforeIfEnabled(this, presentFragment_DialogsActivity) { param ->
            val fragment = param.args[0]
            val args = getArguments_BaseFragment.invoke(fragment) as Bundle?
            if (args == null || args.getBoolean("forward_to", false) || args.getBoolean("for_select", false)) {
                // do not intercept forward and select
                return@hookBeforeIfEnabled
            }
            if (fragment.javaClass == kTopicsFragment) {
                val chatId = args.getLong("chat_id", 0)
                if (chatId == 0L) {
                    // do not intercept chat_id == 0
                    return@hookBeforeIfEnabled
                }
                val newBundle = Bundle().apply {
                    putLong("chat_id", chatId)
                }
                val newFragment = kChatActivity.getConstructor(Bundle::class.java).newInstance(newBundle)
                param.args[0] = newFragment
                // control flow continues.
            } else if (fragment.javaClass == kChatActivity) {
                if (isTopic_ChatActivity.getBoolean(fragment)) {
                    // unset forum by replacing with a new fragment
                    val newFragment = kChatActivity.getConstructor(Bundle::class.java).newInstance(args)
                    param.args[0] = newFragment
                }
            }
        }
        return true
    }

}
