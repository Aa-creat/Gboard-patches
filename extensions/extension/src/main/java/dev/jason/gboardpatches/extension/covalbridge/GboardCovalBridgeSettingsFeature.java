package dev.jason.gboardpatches.extension.covalbridge;

import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.jason.gboardpatches.extension.R;
import dev.jason.gboardpatches.extension.settings.GboardPatchesFeatureAvailability;
import dev.jason.gboardpatches.extension.settings.GboardPatchesIcons;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettingsContract;
import dev.jason.gboardpatches.extension.settings.GboardSettingsText;

/**
 * Mod Settings page for Coval Synergy Bridge (fallback pairing entry, status, privacy controls).
 */
public final class GboardCovalBridgeSettingsFeature implements GboardPatchesSettingsContract.Feature {
    public GboardCovalBridgeSettingsFeature(Context context) {
    }

    @Override
    public String getEntryTitle() {
        return GboardCovalBridgeStrings.title();
    }

    @Override
    public String getEntrySummary() {
        return GboardCovalBridgeStrings.summary();
    }

    @Override
    public int getEntryIcon() {
        return GboardPatchesIcons.LAN;
    }

    @Override
    public String getEntryTone() {
        return "teal";
    }

    @Override
    public boolean isAvailable(Context lookupContext) {
        return GboardPatchesFeatureAvailability.hasFeature(
                lookupContext, GboardPatchesFeatureAvailability.FEATURE_COVAL_BRIDGE);
    }

    @Override
    public GboardPatchesSettingsContract.Screen buildScreen(
            GboardPatchesSettingsContract.FeatureHost host) {
        Context ctx = host.getContext();
        boolean enabled = GboardCovalBridgeSettings.isEnabled(ctx);
        boolean clipboardEnabled = GboardCovalBridgeSettings.isClipboardSyncEnabled(ctx);
        boolean allowPassword = GboardCovalBridgeSettings.isPasswordBlindTypingAllowed(ctx);
        boolean paired = GboardCovalBridgeSettings.isPaired(ctx);
        boolean connected = GboardCovalBridgeRuntime.isConnected();
        String pinnedSha = GboardCovalBridgeSettings.getPinnedCertSha256(ctx);
        String denylistRaw = GboardCovalBridgeSettings.getDenylistRaw(ctx);

        String statusTitle;
        String statusSummary;
        GboardPatchesSettingsContract.StatusTone statusTone;
        if (!enabled) {
            statusTitle = GboardCovalBridgeStrings.statusDisabled();
            statusSummary = GboardCovalBridgeStrings.statusDisabledSummary();
            statusTone = GboardPatchesSettingsContract.StatusTone.NEUTRAL;
        } else if (paired && connected) {
            statusTitle = GboardCovalBridgeStrings.statusConnected();
            statusSummary = GboardCovalBridgeStrings.statusPinnedPrefix()
                    + GboardCovalBridgeSettings.formatShortFingerprint(pinnedSha);
            statusTone = GboardPatchesSettingsContract.StatusTone.INFO;
        } else if (paired) {
            statusTitle = GboardCovalBridgeStrings.statusPairedIdle();
            statusSummary = GboardCovalBridgeStrings.statusPinnedPrefix()
                    + GboardCovalBridgeSettings.formatShortFingerprint(pinnedSha);
            statusTone = GboardPatchesSettingsContract.StatusTone.NEUTRAL;
        } else {
            statusTitle = GboardCovalBridgeStrings.statusUnpaired();
            statusSummary = GboardCovalBridgeStrings.statusUnpairedSummary();
            statusTone = GboardPatchesSettingsContract.StatusTone.WARNING;
        }

        List<GboardPatchesSettingsContract.StatusBlock> statusBlocks = Collections.singletonList(
                new GboardPatchesSettingsContract.StatusBlock(statusTitle, statusSummary, statusTone));

        List<GboardPatchesSettingsContract.Row> coreRows = new ArrayList<>();
        coreRows.add(new GboardPatchesSettingsContract.ToggleRow(
                GboardCovalBridgeStrings.enabledTitle(),
                GboardCovalBridgeStrings.enabledSummary(),
                true,
                enabled,
                value -> {
                    GboardCovalBridgeSettings.setEnabled(ctx, value);
                    if (value) {
                        GboardCovalBridgeRuntime.resetBackoffAndReconnect(ctx);
                    }
                    GboardPatchesSettingsContract.refresh(host);
                }));
        coreRows.add(new GboardPatchesSettingsContract.ToggleRow(
                GboardCovalBridgeStrings.clipboardTitle(),
                GboardCovalBridgeStrings.clipboardSummary(),
                enabled,
                clipboardEnabled,
                value -> {
                    GboardCovalBridgeSettings.setClipboardSyncEnabled(ctx, value);
                    GboardPatchesSettingsContract.refresh(host);
                }));

        List<GboardPatchesSettingsContract.Row> pairingRows = new ArrayList<>();
        pairingRows.add(new GboardPatchesSettingsContract.ActionRow(
                GboardCovalBridgeStrings.pairTitle(),
                GboardCovalBridgeStrings.pairSummary(),
                enabled,
                () -> {
                    GboardCovalBridgeRuntime.triggerPairingFromUi(ctx);
                    GboardPatchesSettingsContract.refresh(host);
                }));
        pairingRows.add(new GboardPatchesSettingsContract.ActionRow(
                GboardCovalBridgeStrings.unpairTitle(),
                GboardCovalBridgeStrings.unpairSummary(),
                paired,
                () -> {
                    GboardCovalBridgeRuntime.disconnectAndUnpair(ctx);
                    GboardPatchesSettingsContract.refresh(host);
                }));

        List<GboardPatchesSettingsContract.Row> privacyRows = new ArrayList<>();
        privacyRows.add(new GboardPatchesSettingsContract.ToggleRow(
                GboardCovalBridgeStrings.passwordTitle(),
                GboardCovalBridgeStrings.passwordSummary(),
                enabled,
                allowPassword,
                value -> {
                    GboardCovalBridgeSettings.setPasswordBlindTypingAllowed(ctx, value);
                    GboardPatchesSettingsContract.refresh(host);
                }));
        privacyRows.add(new GboardPatchesSettingsContract.ActionRow(
                GboardCovalBridgeStrings.denylistTitle(),
                denylistRaw.isEmpty() ? GboardCovalBridgeStrings.denylistEmpty() : denylistRaw,
                enabled,
                () -> GboardPatchesSettingsContract.showTextInputDialog(
                        host,
                        GboardCovalBridgeStrings.denylistTitle(),
                        GboardCovalBridgeStrings.denylistHint(),
                        denylistRaw,
                        value -> {
                            GboardCovalBridgeSettings.setDenylistRaw(ctx, value);
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        List<GboardPatchesSettingsContract.Section> sections = new ArrayList<>();
        sections.add(new GboardPatchesSettingsContract.Section(
                GboardCovalBridgeStrings.sectionCore(), coreRows));
        sections.add(new GboardPatchesSettingsContract.Section(
                GboardCovalBridgeStrings.sectionPairing(), pairingRows));
        sections.add(new GboardPatchesSettingsContract.Section(
                GboardCovalBridgeStrings.sectionPrivacy(), privacyRows));

        String title = getEntryTitle();
        return new GboardPatchesSettingsContract.Screen(
                title,
                GboardSettingsText.get(ctx, R.string.gboard_patches_header_badge),
                title,
                getEntrySummary(),
                statusBlocks,
                sections,
                GboardPatchesSettingsContract.RefreshPolicy.liveStatusOnly(2_000L),
                GboardPatchesSettingsContract.PanelStyle.FLAT,
                null,
                Collections.emptyList(),
                false);
    }
}
