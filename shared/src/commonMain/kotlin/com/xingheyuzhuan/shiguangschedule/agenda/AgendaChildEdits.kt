package com.xingheyuzhuan.shiguangschedule.agenda

/** Child controls edit this draft. A promotion is not a write until the parent is saved. */
internal data class AgendaChildEdits(
    val text: Map<Long?, List<String>>,
    val checked: Map<Long, Boolean> = emptyMap(),
    val promoted: Set<Long> = emptySet()
) {
    val additions get() = text[null].orEmpty().map(String::trim).filter(String::isNotEmpty)

    /** Calendar exports use exactly the edited list, including unsaved lines but excluding promotions. */
    fun <T> preview(rows: List<T>, id: (T) -> Long, title: (T) -> String, completed: (T) -> Boolean,
                    create: (Long, String, Boolean) -> T): List<T> = buildList {
        for (row in rows) {
            val key = id(row)
            if (key in promoted) continue
            val name = if (key in text) text[key]?.singleOrNull().orEmpty().trim() else title(row)
            if (name.isNotEmpty()) add(create(key, name, checked[key] ?: completed(row)))
        }
        additions.forEachIndexed { index, value -> add(create(-1L - index, value, false)) }
    }
}

internal data class AgendaReviewItem<D>(
    val draft: D, val children: List<String>, val completed: Boolean = false
)
