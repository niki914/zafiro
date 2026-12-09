package com.niki914.zafiro.app.ui.settings.form

import androidx.annotation.StringRes

data class FormFieldSpec<State, Field>(
    val id: Field,
    @param:StringRes val labelRes: Int,
    val getter: (State) -> Any?,
)

// WHY: null baseline means persisted state is still loading (no unsaved changes); create mode must pass an initial empty state.
class FormSpec<State, Field>(
    val fields: List<FormFieldSpec<State, Field>>,
) {
    fun hasChanges(baseline: State?, current: State): Boolean {
        if (baseline == null) return false
        return fields.any { !areValuesEqual(it.getter(baseline), it.getter(current)) }
    }

    fun dirtyFieldLabelRes(baseline: State?, current: State): List<Int> {
        if (baseline == null) return emptyList()
        return fields.filter { !areValuesEqual(it.getter(baseline), it.getter(current)) }
            .map { it.labelRes }
            .distinct()
    }

    private fun areValuesEqual(a: Any?, b: Any?): Boolean {
        return when {
            a === b -> true
            a == null || b == null -> false
            a is Array<*> && b is Array<*> -> a.contentDeepEquals(b)
            a is BooleanArray && b is BooleanArray -> a.contentEquals(b)
            a is ByteArray && b is ByteArray -> a.contentEquals(b)
            a is CharArray && b is CharArray -> a.contentEquals(b)
            a is ShortArray && b is ShortArray -> a.contentEquals(b)
            a is IntArray && b is IntArray -> a.contentEquals(b)
            a is LongArray && b is LongArray -> a.contentEquals(b)
            a is FloatArray && b is FloatArray -> a.contentEquals(b)
            a is DoubleArray && b is DoubleArray -> a.contentEquals(b)
            else -> a == b
        }
    }
}

class FormSpecBuilder<State, Field> {
    private val fieldList = mutableListOf<FormFieldSpec<State, Field>>()

    fun field(
        id: Field,
        @StringRes labelRes: Int,
        getter: (State) -> Any?,
    ) {
        fieldList.add(FormFieldSpec(id = id, labelRes = labelRes, getter = getter))
    }

    fun build(): FormSpec<State, Field> = FormSpec(fieldList.toList())
}

inline fun <State, Field> buildFormSpec(
    builderAction: FormSpecBuilder<State, Field>.() -> Unit,
): FormSpec<State, Field> {
    return FormSpecBuilder<State, Field>().apply(builderAction).build()
}
