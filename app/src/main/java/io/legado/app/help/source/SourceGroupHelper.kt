package io.legado.app.help.source

import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.BookSource

/**
 * 导入书源时按媒介类型智能分组。
 *
 * 规则（自上而下，先命中先归类）：
 * 1. 命中 18+ 关键词 → 单独归入「18+」分组（优先于媒介类型）。
 * 2. 视频 / 音频 / 漫画：优先看 bookSourceType，其次看名称/分组/URL 关键词。
 * 3. 其余默认归入「小说」。
 *
 * 分组名使用固定中文，作为用户可读的数据标签，不随系统语言变化。
 */
object SourceGroupHelper {

    const val GROUP_NOVEL = "小说"
    const val GROUP_MANGA = "漫画"
    const val GROUP_VIDEO = "视频"
    const val GROUP_AUDIO = "音频"
    const val GROUP_ADULT = "18+"

    private val adultKeywords = listOf(
        "18+", "18comic", "18禁", "成人", "里番", "无码", "有码", "色情", "情色",
        "黄文", "肉文", "车文", "修车", "草榴", "涩涩", "涩", "禁漫", "工口", "绅士",
        "hentai", "porn", "🔞", "扒衣", "脱衣", "肉番"
    )

    private val videoKeywords = listOf(
        "视频", "影视", "电影", "电视剧", "短剧", "剧集", "番剧", "动漫",
        "bilibili", "bili", "youtube", "磁力", "种子", "采集", "资源"
    )

    private val audioKeywords = listOf(
        "听书", "音频", "有声", "广播剧", "评书", "电台", "收音", "fm", "radio"
    )

    private val mangaKeywords = listOf(
        "漫画", "manhua", "manga", "comic", "画本", "本子", "包子漫画", "拷贝漫画"
    )

    /** 返回该源应归入的分组名。 */
    fun autoGroup(source: BookSource): String {
        val haystack = buildString {
            append(source.bookSourceName.orEmpty().lowercase())
            append(' ')
            append(source.bookSourceGroup.orEmpty().lowercase())
            append(' ')
            append(source.bookSourceUrl.orEmpty().lowercase())
        }
        if (adultKeywords.any { haystack.contains(it) }) return GROUP_ADULT
        return when {
            source.bookSourceType == BookSourceType.video ||
                videoKeywords.any { haystack.contains(it) } -> GROUP_VIDEO
            source.bookSourceType == BookSourceType.audio ||
                audioKeywords.any { haystack.contains(it) } -> GROUP_AUDIO
            source.bookSourceType == BookSourceType.image ||
                mangaKeywords.any { haystack.contains(it) } -> GROUP_MANGA
            else -> GROUP_NOVEL
        }
    }
}
