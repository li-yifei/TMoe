package cc.ioctl.tmoe.hook.func

import android.view.View
import android.widget.LinearLayout
import cc.ioctl.tmoe.base.annotation.FunctionHookEntry
import cc.ioctl.tmoe.hook.base.CommonDynamicHook
import cc.ioctl.tmoe.rtti.deobf.AdditionalUiHookSymbols
import cc.ioctl.tmoe.rtti.deobf.HostSymbolCache
import com.github.kyuubiran.ezxhelper.utils.hookAfter
import com.github.kyuubiran.ezxhelper.utils.hookBefore
import com.github.kyuubiran.ezxhelper.utils.loadClass
import com.github.kyuubiran.ezxhelper.utils.loadClassOrNull
import java.lang.reflect.Field
import java.lang.reflect.Method

//https://github.com/DrKLO/Telegram/blob/master/TMessagesProj/src/main/java/org/telegram/ui/Components/ChatGreetingsView.java
@FunctionHookEntry
object ProhibitChatGreetings : CommonDynamicHook() {

    override fun initOnce(): Boolean {
        val named = loadClassOrNull("org.telegram.ui.Components.ChatGreetingsView")
        val (cgv, fields) = if (named != null) {
            named to listOf("stickerToSendView", "descriptionView")
                .map { named.getDeclaredField(it).apply { isAccessible = true } }
        } else {
            HostSymbolCache.resolve("chat_greetings", 3,
                { index ->
                    val s = AdditionalUiHookSymbols.greetings(index)
                    arrayOf(s.className, s.hiddenViewFields[0], s.hiddenViewFields[1])
                },
                { d ->
                    val cls = loadClass(d[0])
                    val resolvedFields = listOf(d[1], d[2])
                        .map { cls.getDeclaredField(it).apply { isAccessible = true } }
                    cls to resolvedFields
                })
        }
        for (method in cgv.declaredMethods) {
            when (method.name) {
                "onMeasure" -> onMeasure(method, fields)
                "setListener",
                "setSticker",
                "fetchSticker" -> {
                    method.hookBefore {
                        if (!isEnabled) return@hookBefore
                        it.result = null
                    }
                }


            }
        }
        return true
    }

    private fun onMeasure(method: Method, fields: List<Field>) {
        method.hookAfter {
            if (!isEnabled) return@hookAfter

            fields.forEach { field -> (field.get(it.thisObject) as View).visibility = View.GONE }

            val chatGreetingsView = it.thisObject as LinearLayout
            chatGreetingsView.background = null

        }
    }
}
