package io.legado.app.help.book

import android.content.Context
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.lib.dialogs.alert
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 书架分组与书架内容的自动匹配。
 *
 * 1. 媒介类型归类：书籍/漫画/音频/视频是 legado 内置的虚拟分类，按 [Book.type] 的二进制位
 *    自动筛选，书籍天然落到对应大类，无需在数据库里建组。
 * 2. 题材标签匹配：把书籍的题材标签（书源提供的 kind，如 玄幻、都市）与用户分组名比对，
 *    命中则把书归入该分组；没有同名分组时自动新建一个题材分组。
 *
 * 另外保留「清理题材分组」能力，用于把书籍退回纯媒介大类。
 */
object BookAutoGroupHelper {

    private val kindSeparatorRegex = Regex("[,，;；、|/\\n\\r]+")

    /** 系统媒介分类（虚拟分组，不在数据库中） */
    val mediaGroupIds = listOf(BookGroup.IdNovel, BookGroup.IdImage, BookGroup.IdAudio, BookGroup.IdVideo)

    /** 媒介大类统计 */
    data class MediaCount(val groupId: Long, val name: String, val count: Int)

    /** 自动匹配预览 */
    data class MatchPreview(
        val bookCount: Int,
        val newGroupNames: List<String>,
        val matchedGroupNames: List<String>,
        val mediaCounts: List<MediaCount>
    )

    /** 自动匹配结果 */
    data class MatchResult(
        val createdGroups: List<String>,
        val matchedBooks: Int,
        val mediaCounts: List<MediaCount>
    )

    private class MatchPlan(
        val newGroups: List<BookGroup>,
        val changedBooks: List<Book>,
        val reusedGroupNames: List<String>
    )

    /** 书架上的书（排除临时阅读书籍） */
    suspend fun shelfBooks(): List<Book> = withContext(IO) {
        appDb.bookDao.all.filterNot { it.isNotShelf }
    }

    /** 书籍的题材标签 */
    private fun Book.kindTags(): List<String> {
        val kind = kind?.takeIf { it.isNotBlank() } ?: return emptyList()
        return kind.split(kindSeparatorRegex)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /** 媒介大类统计：书籍/漫画/音频/视频 */
    fun mediaCounts(books: List<Book>): List<MediaCount> = listOf(
        MediaCount(
            BookGroup.IdNovel,
            appCtx.getString(R.string.novel),
            books.count { it.type and BookType.text > 0 }
        ),
        MediaCount(
            BookGroup.IdImage,
            appCtx.getString(R.string.manga),
            books.count { it.type and BookType.image > 0 }
        ),
        MediaCount(
            BookGroup.IdAudio,
            appCtx.getString(R.string.audio),
            books.count { it.type and BookType.audio > 0 }
        ),
        MediaCount(
            BookGroup.IdVideo,
            appCtx.getString(R.string.video),
            books.count { it.type and BookType.video > 0 }
        )
    )

    /** 每个分组匹配到的书架书籍数 */
    fun groupCounts(books: List<Book>, groups: List<BookGroup>): Map<Long, Int> {
        val userGroups = groups.filter { it.groupId > 0 }
        val userGroupIds = userGroups.fold(0L) { acc, group -> acc or group.groupId }
        val counts = HashMap<Long, Int>()
        fun add(id: Long) {
            counts[id] = (counts[id] ?: 0) + 1
        }
        books.forEach { book ->
            add(BookGroup.IdAll)
            if (book.type and BookType.local > 0) add(BookGroup.IdLocal)
            if (book.type and BookType.text > 0) add(BookGroup.IdNovel)
            if (book.type and BookType.image > 0) add(BookGroup.IdImage)
            if (book.type and BookType.audio > 0) add(BookGroup.IdAudio)
            if (book.type and BookType.video > 0) add(BookGroup.IdVideo)
            if (book.type and BookType.updateError > 0) add(BookGroup.IdError)
            if (userGroupIds and book.group == 0L && book.type and BookType.local == 0) {
                add(BookGroup.IdUngrouped)
            }
            userGroups.forEach { group ->
                if (book.group and group.groupId > 0) add(group.groupId)
            }
        }
        return counts
    }

    /**
     * 生成匹配方案：题材标签命中已有分组则复用，没有则新建分组；
     * 书籍按命中的分组追加位掩码（保留用户手动分配的分组）。
     */
    private fun buildPlan(books: List<Book>, groups: List<BookGroup>): MatchPlan {
        val userGroups = groups.filter { it.groupId > 0 }
        val groupByName = userGroups.associateBy { it.groupName.trim().lowercase() }
        val usedIds = userGroups.map { it.groupId }.toMutableSet()
        var order = groups.maxOfOrNull { it.order } ?: 0
        val newGroups = mutableListOf<BookGroup>()
        val reusedGroupNames = mutableListOf<String>()
        val tagToGroupId = LinkedHashMap<String, Long>()

        val tags = LinkedHashSet<String>()
        books.forEach { book -> tags.addAll(book.kindTags()) }
        tags.forEach { tag ->
            val exist = groupByName[tag.lowercase()]
            if (exist != null) {
                reusedGroupNames.add(exist.groupName)
                tagToGroupId[tag] = exist.groupId
            } else if (userGroups.size + newGroups.size < 64) {
                var id = 1L
                while (id in usedIds) id = id.shl(1)
                usedIds.add(id)
                newGroups.add(BookGroup(groupId = id, groupName = tag, order = ++order))
                tagToGroupId[tag] = id
            }
        }

        val changedBooks = mutableListOf<Book>()
        books.forEach { book ->
            var mask = book.group
            book.kindTags().forEach { tag ->
                tagToGroupId[tag]?.let { mask = mask or it }
            }
            if (mask != book.group) changedBooks.add(book.copy(group = mask))
        }
        return MatchPlan(newGroups, changedBooks, reusedGroupNames)
    }

    /** 自动匹配预览 */
    suspend fun previewMatch(): MatchPreview = withContext(IO) {
        val books = shelfBooks()
        val groups = appDb.bookGroupDao.all
        val plan = buildPlan(books, groups)
        MatchPreview(
            bookCount = books.size,
            newGroupNames = plan.newGroups.map { it.groupName },
            matchedGroupNames = plan.reusedGroupNames.distinct(),
            mediaCounts = mediaCounts(books)
        )
    }

    /**
     * 执行自动匹配：新建缺失的题材分组，并把书籍归入匹配的分组。
     *
     * @return Pair(新建的分组名, 被归类的书籍数)
     */
    suspend fun autoMatch(): MatchResult = withContext(IO) {
        val books = shelfBooks()
        val groups = appDb.bookGroupDao.all
        val plan = buildPlan(books, groups)
        if (plan.newGroups.isNotEmpty()) {
            appDb.bookGroupDao.insert(*plan.newGroups.toTypedArray())
        }
        if (plan.changedBooks.isNotEmpty()) {
            appDb.bookDao.update(*plan.changedBooks.toTypedArray())
        }
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
        MatchResult(
            createdGroups = plan.newGroups.map { it.groupName },
            matchedBooks = plan.changedBooks.size,
            mediaCounts = mediaCounts(books)
        )
    }

    /**
     * 展示「自动匹配分组」确认弹窗：先给出媒介归类与待建分组的预览，确认后执行。
     */
    suspend fun showAutoMatchDialog(context: Context, scope: CoroutineScope, onDone: () -> Unit = {}) {
        val preview = previewMatch()
        val mediaText = preview.mediaCounts.joinToString("、") { "${it.name} ${it.count}本" }
        val message = buildString {
            append(context.getString(R.string.auto_match_group_message, preview.bookCount))
            append("\n")
            append(mediaText)
            if (preview.newGroupNames.isNotEmpty()) {
                append("\n")
                append(
                    context.getString(
                        R.string.auto_match_group_new,
                        preview.newGroupNames.take(10).joinToString("、"),
                        if (preview.newGroupNames.size > 10) " 等 ${preview.newGroupNames.size} 个" else ""
                    )
                )
            }
        }
        context.alert(R.string.auto_match_group) {
            setMessage(message)
            noButton()
            okButton {
                scope.launch {
                    val result = autoMatch()
                    context.toastOnUi(
                        context.getString(
                            R.string.auto_match_group_done,
                            result.createdGroups.size,
                            result.matchedBooks
                        )
                    )
                    onDone()
                }
            }
        }
    }

    /** 收集所有书的 kind 标签，作为「历史题材分组名」候选集 */
    private fun collectKindNames(books: List<Book>): Set<String> {
        val names = HashSet<String>()
        books.forEach { book ->
            book.kindTags().forEach { names.add(it) }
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
        findKindGroups(shelfBooks()).map { it.groupName }
    }

    /**
     * 清理题材分组，书籍按 type 位自动归入内置大类。
     *
     * @return Pair(清理的题材分组数, 解除引用的书籍数)
     */
    suspend fun autoGroupByType(): Pair<Int, Int> = withContext(IO) {
        val books = shelfBooks()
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
