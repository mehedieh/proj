package com.mehedi.fndrcam.editor

/**
 * Unlimited undo / redo. Every committed change is a step (label + resulting state); the History
 * sheet can jump to any step. Jumping back and then editing drops the steps after it.
 */
class History(initial: EditState = EditState()) {

    data class Step(val label: String, val state: EditState)

    private val steps = ArrayList<Step>().apply { add(Step("Original", EditState())) }
    var index = 0
        private set

    init {
        if (initial != EditState()) commit("Opened edit", initial)
    }

    val current: EditState get() = steps[index].state
    val all: List<Step> get() = steps.toList()
    val canUndo get() = index > 0
    val canRedo get() = index < steps.size - 1

    /** Records a new step. Consecutive changes with the same label (one slider drag) merge. */
    fun commit(label: String, state: EditState, merge: Boolean = false) {
        if (state == current) return
        while (steps.size > index + 1) steps.removeAt(steps.size - 1)
        if (merge && index > 0 && steps[index].label == label) {
            steps[index] = Step(label, state)
        } else {
            steps.add(Step(label, state))
            index = steps.size - 1
        }
    }

    fun undo(): EditState { if (canUndo) index--; return current }
    fun redo(): EditState { if (canRedo) index++; return current }
    fun jumpTo(i: Int): EditState { index = i.coerceIn(0, steps.size - 1); return current }
}
