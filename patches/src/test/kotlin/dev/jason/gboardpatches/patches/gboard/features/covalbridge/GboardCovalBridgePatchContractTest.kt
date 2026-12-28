package dev.jason.gboardpatches.patches.gboard.features.covalbridge

import dev.jason.gboardpatches.patches.gboard.registry.GboardPublishedPatchCatalog
import dev.jason.gboardpatches.patches.gboard.registry.gboardCovalBridgePatch
import dev.jason.gboardpatches.patches.gboard.shared.accesspoint.gboardAccessPointContributionsPatch
import dev.jason.gboardpatches.patches.gboard.shared.childElements
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class GboardCovalBridgePatchContractTest {
    @Test
    fun `manifest patch adds only coval queries entry with zero permissions and zero components`() {
        val document = parseManifest(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="com.google.android.inputmethod.latin">
                <application android:name="com.google.android.apps.inputmethod.latin.LatinApp" />
            </manifest>
            """.trimIndent(),
        )

        applyGboardCovalBridgeManifest(document)
        // Idempotent second pass.
        applyGboardCovalBridgeManifest(document)

        val root = document.documentElement
        assertTrue(root.childElements("uses-permission").none())
        val application = root.childElements("application").single()
        assertTrue(application.childElements("service").none())
        assertTrue(application.childElements("receiver").none())
        assertTrue(application.childElements("provider").none())
        assertTrue(application.childElements("activity").none())

        val queries = root.childElements("queries").single()
        val packages = queries.childElements("package").toList()
        assertEquals(1, packages.size)
        assertEquals(COVAL_PACKAGE_NAME, packages.single().getAttribute("android:name"))
    }

    @Test
    fun `public patch is registered and wires marker manifest lifecycle and access points`() {
        val registrations = GboardPublishedPatchCatalog.morpheRegistrations
        val registered = registrations.single { it.name == "Coval Synergy Bridge" }
        assertSame(gboardCovalBridgePatch, registered)

        val deps = gboardCovalBridgePatch.dependencies
        assertTrue(deps.any { it === gboardCovalBridgeFeatureMarkerPatch })
        assertTrue(deps.any { it === gboardCovalBridgeManifestPatch })
        assertTrue(deps.any { it === gboardCovalBridgeLifecyclePatch })
        assertTrue(deps.any { it === gboardAccessPointContributionsPatch })
    }

    private fun parseManifest(xml: String) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = false }
        .newDocumentBuilder()
        .parse(InputSource(StringReader(xml)))
}
