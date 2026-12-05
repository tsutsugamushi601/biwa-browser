package jp.hazuki.yuzubrowser.legacy.utils.stack

abstract class SingleStack<T> {
    private var pause = false
    private var stack: T? = null

    fun onResume() {
        pause = false
        val item = stack
        if (item != null) {
            processItem(item)
            stack = null
        }
    }

    fun onPause() {
        pause = true
    }

    fun addItem(item: T) {
        if (pause) {
            stack = item
        } else {
            processItem(item)
        }
    }

    protected abstract fun processItem(item: T)
}
