package io.legado.app.help.source

import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.cnCompare

/**
 * 源排序方式（发现页书源 / 订阅页订阅源 通用）。
 * 排序结果会持久化写回各源的 customOrder。
 */
enum class SourceSortMode {
    Order,       // 顺序（按当前 customOrder 升序）
    Reverse,     // 倒序（按当前 customOrder 降序）
    ImportTime,  // 按导入/更新时间（lastUpdateTime，新在前）
    Pinyin,      // 按拼音（中文按读音）
    Alpha,       // 字母 A-Z（按字符串自然序）
    Domain       // 同名/同网站：按域名归并，同站内按名称
}

/**
 * 通用排序：给定各字段取值函数，返回排好序的列表（不修改 customOrder）。
 */
object SourceSortHelper {

    fun <T> sorted(
        items: List<T>,
        mode: SourceSortMode,
        orderOf: (T) -> Int,
        nameOf: (T) -> String,
        urlOf: (T) -> String,
        lastUpdateOf: (T) -> Long
    ): List<T> = when (mode) {
        SourceSortMode.Order -> items.sortedBy(orderOf)
        SourceSortMode.Reverse -> items.sortedByDescending(orderOf)
        SourceSortMode.ImportTime -> items.sortedWith(
            compareByDescending(lastUpdateOf).thenBy(orderOf)
        )
        SourceSortMode.Pinyin -> items.sortedWith { a, b -> nameOf(a).cnCompare(nameOf(b)) }
        SourceSortMode.Alpha -> items.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { nameOf(it) }
        )
        SourceSortMode.Domain -> items.sortedWith(
            compareBy<T> { host(urlOf(it)) }
                .thenBy { nameOf(it) }
                .thenBy(orderOf)
        )
    }

    private fun host(url: String): String =
        NetworkUtils.getSubDomainOrNull(url)?.lowercase() ?: "#"
}
