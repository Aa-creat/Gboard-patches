package dev.jason.gboardpatches.patches.gboard.features.covalbridge

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import dev.jason.gboardpatches.patches.gboard.shared.applyVoidExitLifecycleDelegate
import dev.jason.gboardpatches.patches.gboard.shared.findMutableMethodOrThrow
import dev.jason.gboardpatches.patches.gboard.shared.gboardPatchesExtensionCarrierPatch
import dev.jason.gboardpatches.patches.gboard.shared.isInvoke
import dev.jason.gboardpatches.patches.gboard.shared.isMethodReference
import dev.jason.gboardpatches.patches.gboard.shared.isOpcode
import dev.jason.gboardpatches.patches.gboard.shared.isRegisterOperation
import dev.jason.gboardpatches.patches.gboard.shared.returnInstructionIndices
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeAbiCatalog
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeCallEmitter
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeCallId
import dev.jason.gboardpatches.patches.shared.Constants.COMPATIBILITY_GBOARD

internal val gboardCovalBridgeLifecyclePatch = bytecodePatch(
    description = "注入 Coval Synergy Bridge InputMethodService 生命週期與軟鍵盤隱藏租約薄 delegate。",
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    dependsOn(gboardPatchesExtensionCarrierPatch)

    execute {
        GboardCovalBridgeTargets.validate(this)
        findMutableMethodOrThrow(GboardCovalBridgeTargets.onStartInput)
            .applyCovalEntryDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_ON_INPUT_STARTING,
                "p0 .. p1",
            )
        findMutableMethodOrThrow(GboardCovalBridgeTargets.onStartInputView)
            .applyCovalEntryDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_ON_INPUT_VIEW_STARTING,
                "p0 .. p1",
            )
        findMutableMethodOrThrow(GboardCovalBridgeTargets.onFinishInput)
            .applyCovalEntryDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_ON_INPUT_FINISHING,
                "p0",
            )
        findMutableMethodOrThrow(GboardCovalBridgeTargets.onFinishInputView)
            .applyCovalEntryDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_ON_INPUT_VIEW_FINISHING,
                "p0",
            )
        findMutableMethodOrThrow(GboardCovalBridgeTargets.onWindowHidden)
            .applyVoidExitLifecycleDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_ON_INPUT_WINDOW_HIDDEN,
                "p0",
            )
        findMutableMethodOrThrow(GboardCovalBridgeTargets.onDestroy)
            .applyCovalEntryDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_ON_SERVICE_DESTROY,
                "p0",
            )
        GboardCovalBridgeTargets.findOptionalEvaluateInputViewShown(this)
            ?.applyCovalBooleanReturnDelegate(
                RuntimeCallId.COVAL_BRIDGE_RUNTIME_SHOULD_SHOW_INPUT_VIEW,
            )
    }
}

internal fun MutableMethod.applyCovalEntryDelegate(call: RuntimeCallId, registerRange: String) {
    val abi = RuntimeAbiCatalog.abi(call)
    val instructions = implementation?.instructions
        ?: error("No instructions in $definingClass->$name")
    val existing = instructions.count { it.isMethodReference(abi.reference) }
    if (existing > 0) {
        check(existing == 1 && instructions[0].isMethodReference(abi.reference)) {
            "Malformed Coval bridge entry delegate in $definingClass->$name"
        }
        return
    }
    addInstructions(0, RuntimeCallEmitter.invoke(call, registerRange))
}

internal fun MutableMethod.applyCovalBooleanReturnDelegate(call: RuntimeCallId) {
    val abi = RuntimeAbiCatalog.abi(call)
    val instructions = implementation?.instructions
        ?: error("No instructions in $definingClass->$name")
    val returns = returnInstructionIndices().filter { instructions[it].isOpcode("RETURN") }
    check(returns.isNotEmpty()) { "No boolean RETURN in $definingClass->$name" }
    val existing = instructions.count { it.isMethodReference(abi.reference) }
    if (existing > 0) {
        check(existing == returns.size && returns.all { returnIndex ->
            val register = (instructions[returnIndex] as OneRegisterInstruction).registerA
            instructions.getOrNull(returnIndex - 2)
                ?.isInvoke("INVOKE_STATIC", abi.reference, register) == true &&
                instructions.getOrNull(returnIndex - 1)
                    ?.isRegisterOperation("MOVE_RESULT", register) == true
        }) { "Malformed Coval bridge boolean delegate in $definingClass->$name" }
        return
    }
    returns.asReversed().forEach { returnIndex ->
        val register = (instructions[returnIndex] as OneRegisterInstruction).registerA
        addInstructions(
            returnIndex,
            """
                ${RuntimeCallEmitter.invoke(call, "v$register")}

                move-result v$register
            """.trimIndent(),
        )
    }
}
