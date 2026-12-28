package dev.jason.gboardpatches.patches.gboard.features.covalbridge

import app.morphe.patcher.patch.BytecodePatchContext
import dev.jason.gboardpatches.patches.gboard.shared.GboardMethodTarget
import dev.jason.gboardpatches.patches.gboard.shared.mutableClassOrNull

internal object GboardCovalBridgeTargets {
    private const val OWNER = "Lpki;"
    private const val INPUT_METHOD_SERVICE = "Landroid/inputmethodservice/InputMethodService;"

    val onStartInput = method(
        "onStartInput",
        listOf("Landroid/view/inputmethod/EditorInfo;", "Z"),
    )
    val onStartInputView = method(
        "onStartInputView",
        listOf("Landroid/view/inputmethod/EditorInfo;", "Z"),
    )
    val onFinishInput = method("onFinishInput", emptyList())
    val onFinishInputView = method("onFinishInputView", listOf("Z"))
    val onWindowHidden = method("onWindowHidden", emptyList())
    val onDestroy = method("onDestroy", emptyList())

    fun validate(context: BytecodePatchContext) {
        var current: String? = OWNER
        val visited = mutableSetOf<String>()
        while (current != null && visited.add(current)) {
            if (current == INPUT_METHOD_SERVICE) {
                return
            }
            current = context.mutableClassOrNull(current)?.superclass
        }
        error("Expected $OWNER to descend from $INPUT_METHOD_SERVICE")
    }

    fun findOptionalEvaluateInputViewShown(context: BytecodePatchContext) =
        context.mutableClassOrNull(OWNER)?.methods?.firstOrNull { method ->
            method.name == "onEvaluateInputViewShown" &&
                method.parameterTypes.isEmpty() &&
                method.returnType == "Z"
        }

    private fun method(name: String, parameters: List<String>) = GboardMethodTarget(
        classType = OWNER,
        name = name,
        parameterTypes = parameters,
        returnType = "V",
    )
}
