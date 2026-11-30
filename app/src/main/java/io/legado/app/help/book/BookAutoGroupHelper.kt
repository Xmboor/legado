package io.legado.app.help.book

import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext

/**
 * 按「媒介类型」自动分类书架。
 *
 * legado 已内置四个虚拟主分类：书籍(-102)、漫画(-7)、音频(-3)、视频(-6)，
 * 它们按 [Book.type] 的二进制位自动筛选，无需在数据库里新建分组，也无需改写 book.group。
 * 因此本工具只负责一件事：清理此前「按题材(kind)细分」自动生成的分组，
 * 并解除书籍对这些分组的引用；清理后书籍会自动落入对应的内置大类。
 *
 * 识别规则：分组名与任一本书的 kind 标签完全相同，且 groupId > 0（用户分组）。
 */
object BookAutoGroupHelper {

    private val kindSeparatorRegex = Regex("[,，;；、|/\\n\\r]+")

    /** 收集所有书的 kind 标签，作为「历史题材分组名」候选集 */
    private fun collectKindNames(books: List<Book>): Set<String> {
        val names = HashSet<String>()
        books.forEach { book ->
            val kind = book.kind?.takeIf { it.isNotBlank() } ?: return@forEach
            kind.split(kindSeparatorRegex)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { names.add(it) }
        }
        return names
    }

    /** 找出数据库中「此前按题材自动生成」的分组 */
    private fun findKindGroups(books: List<Book>): List<BookGroup> {
        val kindNames = collectKindNames(books)
        if (kindNames.isEmpty()) return emptyList()
        return appDb.bookGroupDao.all.filter { it.groupId > 0 && it.groupName in kindNames }
    }

    /** 预览将被清理的题材分组名（供确认弹窗展示） */
    suspend fun previewKindGroups(): List<String> = withContext(IO) {
        findKindGroups(appDb.bookDao.all).map { it.groupName }
    }

    /**
     * 清理题材分组，书籍按 type 位自动归入内置大类。
     *
     * @return Pair(清理的题材分组数, 解除引用的书籍数)
     */
    suspend fun autoGroupByType(): Pair<Int, Int> = withContext(IO) {
        val books = appDb.bookDao.all
        val groupsToRemove = findKindGroups(books)
        if (groupsToRemove.isEmpty()) {
            return@withContext Pair(0, 0)
        }

        val removedMask = groupsToRemove.fold(0L) { acc, group -> acc or group.groupId }
        val changedBooks = books.filter { (it.group and removedMask) != 0L }
            .map { it.copy(group = it.group and removedMask.inv()) }

        appDb.bookGroupDao.delete(*groupsToRemove.toTypedArray())
        if (changedBooks.isNotEmpty()) {
            appDb.bookDao.update(*changedBooks.toTypedArray())
        }
        postEvent(EventBus.BOOKSHELF_REFRESH, "")

        Pair(groupsToRemove.size, changedBooks.size)
    }
}
