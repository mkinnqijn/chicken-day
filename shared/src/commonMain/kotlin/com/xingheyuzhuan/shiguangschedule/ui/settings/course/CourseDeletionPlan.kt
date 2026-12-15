package com.xingheyuzhuan.shiguangschedule.ui.settings.course

internal enum class CourseDeletionScope { OpenedScheme, SameNameSchemes }

/** Snapshot shown in the confirmation dialog; changing a draft name cannot widen it. */
internal data class CourseDeletionPlan(
    val savedName: String,
    private val openedId: String?,
    private val savedIds: Set<String>
) {
    val canDeleteOpenedScheme get() = openedId != null && openedId in savedIds
    val schemeCount get() = savedIds.size

    fun idsFor(scope: CourseDeletionScope) = when (scope) {
        CourseDeletionScope.OpenedScheme -> listOfNotNull(openedId?.takeIf(savedIds::contains))
        CourseDeletionScope.SameNameSchemes -> savedIds.toList()
    }
}
