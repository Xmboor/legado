package io.legado.app.ui.rss.article

import android.content.Context
import android.view.ViewGroup
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.RssArticle
import io.legado.app.databinding.ItemRssGlobalResultBinding

/**
 * 订阅源全局搜索结果适配器。
 * 每条显示文章标题 + 来源订阅源名称（标注来源）。
 */
class RssGlobalResultAdapter(
    context: Context,
    private val sourceNames: Map<String, String>,
    private val onItemClick: (RssArticle) -> Unit
) : RecyclerAdapter<RssArticle, ItemRssGlobalResultBinding>(context) {

    override fun getViewBinding(parent: ViewGroup): ItemRssGlobalResultBinding {
        return ItemRssGlobalResultBinding.inflate(inflater, parent, false)
    }

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemRssGlobalResultBinding,
        item: RssArticle,
        payloads: MutableList<Any>
    ) {
        binding.tvResultTitle.text = item.title
        val sourceName = sourceNames[item.origin] ?: item.origin
        binding.tvResultSource.text = listOfNotNull(
            sourceName,
            item.pubDate?.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
    }

    override fun registerListener(holder: ItemViewHolder, binding: ItemRssGlobalResultBinding) {
        binding.root.setOnClickListener {
            getItemByLayoutPosition(holder.layoutPosition)?.let(onItemClick)
        }
    }
}
