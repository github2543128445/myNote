package app.mynote.document

/**
 * 通用有界撤销/重做栈，支持按 [coalesceKey] 合并连续操作（例如连续拖动字号滑块仅算一次撤销）。
 */
class UndoRedoStack<T>(
    initial: T,
    private val maxHistory: Int = 100,
) {
    private data class Entry<T>(
        val value: T,
        val coalesceKey: String? = null,
    )

    private val undoStack = ArrayDeque<Entry<T>>()
    private val redoStack = ArrayDeque<Entry<T>>()
    private var current = Entry(initial)

    val value: T get() = current.value
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /**
     * 提交一次新状态。若与上一次操作共享同一个非空 [coalesceKey]，则就地更新当前状态，不额外压栈。
     */
    fun push(next: T, coalesceKey: String? = null) {
        if (next == current.value) return
        redoStack.clear()
        if (coalesceKey != null && coalesceKey == current.coalesceKey) {
            current = Entry(next, coalesceKey)
            return
        }
        undoStack.addLast(current)
        while (undoStack.size > maxHistory) {
            undoStack.removeFirst()
        }
        current = Entry(next, coalesceKey)
    }

    /**
     * 重置当前基线（如切换笔记或开始新草稿），保留为空历史。
     */
    fun reset(initial: T) {
        undoStack.clear()
        redoStack.clear()
        current = Entry(initial)
    }

    fun undo(): T? {
        if (!canUndo) return null
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current.value
    }

    fun redo(): T? {
        if (!canRedo) return null
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current.value
    }

    /**
     * 结束当前的合并事务（例如滑块松手后下次拖动应当算作新的一步）。
     */
    fun breakCoalesce() {
        current = current.copy(coalesceKey = null)
    }
}
