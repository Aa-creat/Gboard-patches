package dev.jason.gboardpatches.patches.gboard.features.covalbridge

import app.morphe.patcher.patch.resourcePatch
import dev.jason.gboardpatches.patches.gboard.shared.ensureGboardFeatureMarker
import dev.jason.gboardpatches.patches.gboard.shared.gboardPatchesSettingsPatch
import dev.jason.gboardpatches.patches.shared.Constants.COMPATIBILITY_GBOARD

internal val gboardCovalBridgeFeatureMarkerPatch = resourcePatch(
    description = "寫入 Coval Synergy Bridge 啟用標記，控制 4 格快捷選單與設定頁顯示。",
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    dependsOn(gboardPatchesSettingsPatch)

    finalize {
        document("AndroidManifest.xml").use { document ->
            ensureGboardFeatureMarker(document, COVAL_BRIDGE_FEATURE_MARKER)
        }
    }
}

internal const val COVAL_BRIDGE_FEATURE_MARKER =
    "dev.jason.gboardpatches.feature.coval_bridge"
