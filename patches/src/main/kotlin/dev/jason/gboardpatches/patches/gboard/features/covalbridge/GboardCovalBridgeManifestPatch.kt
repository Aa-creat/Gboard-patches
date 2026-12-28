package dev.jason.gboardpatches.patches.gboard.features.covalbridge

import app.morphe.patcher.patch.resourcePatch
import dev.jason.gboardpatches.patches.gboard.shared.childElements
import dev.jason.gboardpatches.patches.gboard.shared.gboardPatchesSettingsPatch
import dev.jason.gboardpatches.patches.gboard.shared.setManifestAndroidAttribute
import dev.jason.gboardpatches.patches.shared.Constants.COMPATIBILITY_GBOARD
import org.w3c.dom.Document
import org.w3c.dom.Element

internal val gboardCovalBridgeManifestPatch = resourcePatch(
    description = "僅於 AndroidManifest.xml 加入 dev.coval.app <queries> 套件可見性宣告（零網路權限、零新增匯出元件）。",
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    dependsOn(gboardPatchesSettingsPatch)

    finalize {
        document("AndroidManifest.xml").use(::applyGboardCovalBridgeManifest)
    }
}

internal fun applyGboardCovalBridgeManifest(document: Document) {
    val manifest = document.documentElement
    val queries = manifest.childElements("queries").firstOrNull()
        ?: document.createElement("queries").also { manifest.appendChild(it) }

    val alreadyDeclared = queries.childElements("package").any { pkgElement ->
        pkgElement.manifestAndroidName() == COVAL_PACKAGE_NAME
    }
    if (!alreadyDeclared) {
        val packageElement = document.createElement("package")
        packageElement.setManifestAndroidAttribute("name", COVAL_PACKAGE_NAME)
        queries.appendChild(packageElement)
    }
}

private fun Element.manifestAndroidName(): String =
    getAttribute("android:name").ifEmpty {
        getAttributeNS("http://schemas.android.com/apk/res/android", "name")
    }

internal const val COVAL_PACKAGE_NAME = "dev.coval.app"
