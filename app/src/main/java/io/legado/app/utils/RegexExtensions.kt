package io.legado.app.utils

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceBook
import io.legado.app.exception.RegexTimeoutException
import io.legado.app.help.RegexJsExtensions
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import splitties.init.appCtx
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 带有超时检测的正则替换。
 *
 * 超时策略（不再重启应用）：
 * 1. 立即以 RegexTimeoutException 恢复调用方，由调用方跳过并停用该规则；
 * 2. 取消后台 job，正则在每次 find() 之间检查协程活性后尽快退出；
 * 3. 单个 find() 内部的最坏回溯仍可能占用一个 IO 线程直到结束，
 *    但不影响应用存活，且该规则被停用后不会再触发。
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun CharSequence.replace(
    name: String,
    regex: Regex,
    replacement: String,
    timeout: Long,
    chapter: BookChapter? = null,
    book: ReplaceBook? = null
): String {
    val charSequence = this@replace
    val isJs = replacement.startsWith("@js:")
    val replacement1 = if (isJs) replacement.substring(4) else replacement
    val reJsExtensions by lazy { RegexJsExtensions(name) }
    return runBlocking {
        suspendCancellableCoroutine { block ->
            Coroutine.async(executeContext = IO) {
                val job = launch {
                    try {
                        val pattern = regex.toPattern()
                        val matcher = pattern.matcher(charSequence)
                        val stringBuffer = StringBuffer()
                        while (matcher.find()) {
                            // 可取消点：规则被停用后尽快释放线程
                            currentCoroutineContext().ensureActive()
                            if (isJs) {
                                val jsResult = RhinoScriptEngine.run {
                                    val bindings = ScriptBindings()
                                    bindings["result"] = matcher.group()
                                    bindings["chapter"] = chapter
                                    bindings["book"] = book
                                    bindings["java"] = reJsExtensions
                                    eval(replacement1, bindings)
                                }.toString()
                                val quotedResult = jsResult.quoteReplacementJs()
                                matcher.appendReplacement(stringBuffer, quotedResult)
                            } else {
                                matcher.appendReplacement(stringBuffer, replacement1)
                            }
                        }
                        matcher.appendTail(stringBuffer)
                        block.resume(stringBuffer.toString())
                    } catch (e: Throwable) {
                        // StackOverflowError 等 Error 也要接住，否则未捕获导致进程重启
                        block.resumeWithException(e)
                    }
                }
                select {
                    job.onJoin {}
                    onTimeout(timeout) {
                        val toastMsg = "替换规则「$name」执行超时，已跳过并自动停用"
                        val exception = RegexTimeoutException(
                            "替换超时\n规则名称:$name\n替换规则:$regex"
                        )
                        block.cancel(exception)
                        job.cancel()
                        appCtx.toastOnUi(toastMsg)
                    }
                }
            }
        }
    }
}
