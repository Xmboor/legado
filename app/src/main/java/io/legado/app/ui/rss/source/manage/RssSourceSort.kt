package io.legado.app.ui.rss.source.manage

/**
 * 订阅源排序方式，与书源管理的排序语义对齐。
 * Default 即手动排序（customOrder）。
 */
enum class RssSourceSort {
    Default, Name, Url, Update, Enable
}
