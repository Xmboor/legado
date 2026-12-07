package io.legado.app.ui.book.group

import android.content.Context
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookGroup
import io.legado.app.databinding.DialogRecyclerViewBinding
import io.legado.app.databinding.ItemBookGroupManageBinding
import io.legado.app.help.book.BookAutoGroupHelper
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.primaryColor
import io.legado.app.ui.widget.recycler.ItemTouchCallback
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.applyUiMenuStyle
import io.legado.app.utils.setLayout
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书籍分组管理
 *
 * 顶部展示系统媒介分类（书籍/漫画/音频/视频），下面展示数据库分组，
 * 每一行显示按书架内容匹配到的书籍数，并提供「自动匹配分组」把书籍归入匹配的分组。
 */
class GroupManageDialog : BaseDialogFragment(R.layout.dialog_recycler_view),
    Toolbar.OnMenuItemClickListener {

    private val viewModel: GroupViewModel by viewModels()
    private val binding by viewBinding(DialogRecyclerViewBinding::bind)
    private val adapter by lazy { GroupAdapter(requireContext()) }
    private var dbGroups: List<BookGroup> = emptyList()
    private var groupCounts: Map<Long, Int> = emptyMap()

    override fun onStart() {
        super.onStart()
        setLayout(0.9f, 0.9f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        binding.toolBar.setBackgroundColor(primaryColor)
        binding.toolBar.setTitle(R.string.group_manage)
        initView()
        initData()
        initMenu()
    }

    private fun initView() {
        binding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerView.addItemDecoration(VerticalDivider(requireContext()))
        binding.recyclerView.adapter = adapter
        val itemTouchCallback = ItemTouchCallback(adapter)
        itemTouchCallback.isCanDrag = true
        ItemTouchHelper(itemTouchCallback).attachToRecyclerView(binding.recyclerView)
        binding.tvOk.setTextColor(requireContext().accentColor)
        binding.tvOk.visible()
        binding.tvOk.setOnClickListener {
            dismissAllowingStateLoss()
        }
    }

    private fun initData() {
        lifecycleScope.launch {
            appDb.bookGroupDao.flowAll().catch {
                AppLog.put("书籍分组管理界面获取分组数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).conflate().collect {
                dbGroups = it
                refreshList()
            }
        }
    }

    /** 重新统计各分组匹配到的书架书籍数并刷新列表 */
    private fun refreshList() {
        lifecycleScope.launch {
            val books = BookAutoGroupHelper.shelfBooks()
            groupCounts = withContext(IO) {
                BookAutoGroupHelper.groupCounts(books, dbGroups)
            }
            adapter.setItems(buildItems())
        }
    }

    /** 系统媒介分类 + 数据库分组 */
    private fun buildItems(): List<BookGroup> {
        val mediaGroups = BookAutoGroupHelper.mediaGroupIds.map {
            BookGroup(
                groupId = it,
                groupName = when (it) {
                    BookGroup.IdNovel -> getString(R.string.novel)
                    BookGroup.IdImage -> getString(R.string.manga)
                    BookGroup.IdAudio -> getString(R.string.audio)
                    else -> getString(R.string.video)
                }
            )
        }
        return mediaGroups + dbGroups.filter { it.groupId !in BookGroup.hiddenInGroupManageIds }
    }

    private fun initMenu() {
        binding.toolBar.setOnMenuItemClickListener(this)
        binding.toolBar.inflateMenu(R.menu.book_group_manage)
        binding.toolBar.menu.applyUiMenuStyle(requireContext())
    }

    override fun onMenuItemClick(item: MenuItem?): Boolean {
        when (item?.itemId) {
            R.id.menu_add -> {
                if (appDb.bookGroupDao.canAddGroup) {
                    showDialogFragment(GroupEditDialog())
                } else {
                    toastOnUi("分组已达上限(64个)")
                }
            }

            R.id.menu_auto_group -> showAutoMatchDialog()
        }
        return true
    }

    /** 按书架内容自动匹配分组 */
    private fun showAutoMatchDialog() {
        lifecycleScope.launch {
            BookAutoGroupHelper.showAutoMatchDialog(requireContext(), lifecycleScope) {
                refreshList()
            }
        }
    }

    private inner class GroupAdapter(context: Context) :
        RecyclerAdapter<BookGroup, ItemBookGroupManageBinding>(context),
        ItemTouchCallback.Callback {

        private var isMoved = false

        override fun getViewBinding(parent: ViewGroup): ItemBookGroupManageBinding {
            return ItemBookGroupManageBinding.inflate(inflater, parent, false)
        }

        override fun convert(
            holder: ItemViewHolder,
            binding: ItemBookGroupManageBinding,
            item: BookGroup,
            payloads: MutableList<Any>
        ) {
            binding.run {
                root.setBackgroundColor(context.backgroundColor)
                val isMedia = item.groupId in BookAutoGroupHelper.mediaGroupIds
                tvGroup.text = if (isMedia) item.groupName else item.getManageName(context)
                tvCount.text = context.getString(R.string.group_book_count, groupCounts[item.groupId] ?: 0)
                tvEdit.isVisible = !isMedia
                swShow.isVisible = !isMedia
            }
        }

        override fun registerListener(holder: ItemViewHolder, binding: ItemBookGroupManageBinding) {
            binding.run {
                tvEdit.setOnClickListener {
                    getItem(holder.layoutPosition)?.let { bookGroup ->
                        showDialogFragment(
                            GroupEditDialog(bookGroup)
                        )
                    }
                }
                swShow.setOnUserCheckedChangeListener { isChecked ->
                    getItem(holder.layoutPosition)?.let {
                        viewModel.upGroup(it.copy(show = isChecked))
                    }
                }
            }
        }

        override fun swap(srcPosition: Int, targetPosition: Int): Boolean {
            // 系统媒介分类不可拖动排序
            if (getItem(srcPosition)?.groupId in BookAutoGroupHelper.mediaGroupIds) return false
            swapItem(srcPosition, targetPosition)
            isMoved = true
            return true
        }

        override fun onClearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            if (isMoved) {
                val userGroups = getItems().filter { it.groupId > 0 }
                userGroups.forEachIndexed { index, item ->
                    item.order = index + 1
                }
                viewModel.upGroup(*userGroups.toTypedArray())
            }
            isMoved = false
        }
    }

}
