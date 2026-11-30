package io.legado.app.help.source

import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.help.config.AppConfig
import io.legado.app.model.Debug
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext

/**
 * 源检测时发现重定向到新网址，自动把源的地址迁移到新域名。
 *
 * 只在「源检测」过程中生效（Debug.isChecking），避免正常阅读/订阅时
 * 偶发重定向误改源地址。迁移采用「保留旧地址路径、只替换 scheme+host」
 * 的策略，尽量维持原有搜索/发现/目录规则路径不变。
 *
 * 数据库迁移参照 RssSourceEditViewModel 中编辑源 URL 的写法：
 * 删除旧源 -> 迁移关联数据(书籍/订阅文章的 origin) -> 插入新源。
 */
object SourceUrlRedirect {

    /** 检测阶段是否启用自动迁移 */
    private val enabled: Boolean
        get() = AppConfig.autoUpdateSourceUrlOnRedirect

    /**
     * 由 WebBook.checkRedirect 调用。
     * @param source 当前被检测的书源
     * @param redirectedUrl 重定向后的最终地址
     */
    suspend fun onBookSourceRedirect(source: BookSource, redirectedUrl: String) {
        if (!enabled || !Debug.isChecking) return
        val newUrl = buildNewUrl(source.bookSourceUrl, redirectedUrl) ?: return
        if (newUrl == source.bookSourceUrl) return
        withContext(IO) {
            runCatching {
                val oldUrl = source.bookSourceUrl
                // 已存在同地址源则不迁移，避免主键冲突
                if (appDb.bookSourceDao.getBookSource(newUrl) != null) return@runCatching
                appDb.bookSourceDao.delete(source)
                appDb.bookDao.updateOrigin(newUrl, oldUrl)
                appDb.searchBookDao.updateOrigin(newUrl, oldUrl)
                val newSource = source.copy(bookSourceUrl = newUrl)
                newSource.lastUpdateTime = System.currentTimeMillis()
                appDb.bookSourceDao.insert(newSource)
                Debug.log(newUrl, "≡检测到新网址,已自动迁移书源地址: $oldUrl -> $newUrl")
            }
        }
    }

    /**
     * 由 Rss.checkRedirect 调用。
     */
    suspend fun onRssSourceRedirect(source: RssSource, redirectedUrl: String) {
        if (!enabled || !Debug.isChecking) return
        val newUrl = buildNewUrl(source.sourceUrl, redirectedUrl) ?: return
        if (newUrl == source.sourceUrl) return
        withContext(IO) {
            runCatching {
                val oldUrl = source.sourceUrl
                if (appDb.rssSourceDao.getByKey(newUrl) != null) return@runCatching
                appDb.rssSourceDao.delete(source)
                appDb.rssStarDao.updateOrigin(newUrl, oldUrl)
                appDb.rssArticleDao.updateOrigin(newUrl, oldUrl)
                appDb.cacheDao.deleteSourceVariables(oldUrl)
                val newSource = source.copy(sourceUrl = newUrl)
                newSource.lastUpdateTime = System.currentTimeMillis()
                appDb.rssSourceDao.insert(newSource)
                Debug.log(newUrl, "≡检测到新网址,已自动迁移订阅源地址: $oldUrl -> $newUrl")
            }
        }
    }

    /**
     * 用重定向地址的 scheme+host 替换源地址中的 scheme+host，保留原路径。
     * 若主域名一致（仅路径变化）返回 null，表示无需迁移。
     */
    private fun buildNewUrl(sourceUrl: String, redirectedUrl: String): String? {
        val oldBase = NetworkUtils.getBaseUrl(sourceUrl) ?: return null
        val newBase = NetworkUtils.getBaseUrl(redirectedUrl) ?: return null
        if (oldBase.equals(newBase, true)) return null
        return newBase + sourceUrl.substring(oldBase.length)
    }
}
