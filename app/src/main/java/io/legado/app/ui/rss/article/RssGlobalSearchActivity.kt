package io.legado.app.ui.rss.article

import android.content.Context
import android.os.Bundle
import androidx.appcompat.widget.SearchView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.databinding.ActivityRssGlobalSearchBinding
import io.legado.app.lib.theme.primaryColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.model.rss.Rss
import io.legado.app.ui.rss.read.ReadRss
import io.legado.app.utils.applyTint
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 订阅源全局搜索：在所有「已启用且配置了 searchUrl」的订阅源中搜索文章，
 * 汇总结果到一个列表，并在每条上标注来源订阅源名称。
 */
class RssGlobalSearchActivity : BaseActivity<ActivityRssGlobalSearchBinding>() {

    override val binding by viewBinding(ActivityRssGlobalSearchBinding::inflate)

    private val sourceNames = HashMap<String, String>()
    private val adapter by lazy {
        RssGlobalResultAdapter(this, sourceNames) { article ->
            // 按文章类型分发：网页走阅读页，图片走图片弹窗，视频走播放器
            ReadRss.readRss(this, article.toRecord())
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.setEdgeEffectColor(primaryColor)
        binding.recyclerView.adapter = adapter
        val searchView = binding.titleBar.findViewById<SearchView>(R.id.search_view)
        searchView.applyTint(primaryTextColor)
        searchView.isSubmitButtonEnabled = true
        searchView.queryHint = getString(R.string.rss_global_search_hint)
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                val key = query?.trim().orEmpty()
                if (key.isBlank()) return true
                searchView.clearFocus()
                doSearch(key)
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean = false
        })
        val initialKey = intent.getStringExtra("key")
        if (!initialKey.isNullOrBlank()) {
            searchView.setQuery(initialKey, false)
            doSearch(initialKey)
        } else {
            binding.tvSearchStatus.text = getString(R.string.rss_global_search_hint)
        }
    }

    private fun doSearch(key: String) = lifecycleScope.launch {
        binding.tvSearchStatus.text = getString(R.string.searching)
        adapter.setItems(emptyList())
        val result = withContext(IO) {
            val sources = appDb.rssSourceDao.all.filter { it.enabled && !it.searchUrl.isNullOrBlank() }
            sourceNames.clear()
            sources.forEach { sourceNames[it.sourceUrl] = it.sourceName }
            val lists = coroutineScope {
                sources.map { source ->
                    async {
                        runCatching {
                            Rss.getArticlesAwait(
                                source.sourceName, source.searchUrl!!, source, 1, key
                            ).first.distinctBy { "${it.origin}|${it.link}|${it.sort}" }
                        }.onFailure {
                            AppLog.put("全局搜索订阅源失败:${source.sourceName}", it)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll()
            }
            lists.flatten()
                .distinctBy { "${it.origin}|${it.link}|${it.sort}" }
                .sortedByDescending { it.pubDate }
        }
        saveArticles(result)
        adapter.setItems(result)
        binding.tvSearchStatus.text = if (result.isEmpty()) {
            getString(R.string.rss_global_search_no_result)
        } else {
            getString(R.string.rss_global_search_result_count, result.size, sourceNames.size)
        }
    }

    /**
     * 搜索结果写入文章表，保证点击结果时能按 origin+link+sort 取到文章并正常打开；
     * 已存在的文章保持原状（保留已读状态与已抓取的正文）。
     */
    private suspend fun saveArticles(articles: List<RssArticle>) = withContext(IO) {
        if (articles.isEmpty()) return@withContext
        var order = System.currentTimeMillis()
        val saved = articles.map { article ->
            article.order = order--
            article
        }
        appDb.rssArticleDao.append(*saved.toTypedArray())
    }

    companion object {
        fun start(context: Context, key: String? = null) {
            context.startActivity<RssGlobalSearchActivity> {
                putExtra("key", key)
            }
        }
    }
}
