package org.aetherlinux.ui.setup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.aetherlinux.compat.CheckId
import org.aetherlinux.compat.CheckResult
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.compat.CompatibilityReport
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.aetherlinux.runtime.linux.setup.InstallProfile
import org.aetherlinux.runtime.linux.setup.ProfileSizes
import org.aetherlinux.runtime.linux.setup.SetupStage
import org.aetherlinux.runtime.linux.setup.SetupStatus
import org.aetherlinux.runtime.linux.setup.VerificationOutcome
import org.aetherlinux.ui.Screenshots
import org.aetherlinux.ui.theme.AetherPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Der zustandslose Assistent mit klar gekennzeichneten Beispielzuständen
 * (keine Gerätedaten) in Tablet-, Split-Screen- und Telefongröße.
 */
@RunWith(RobolectricTestRunner::class)
class SetupWizardUiTest {
    @get:Rule val compose = createComposeRule()

    private val sizes = ProfileSizes.bundled

    private fun show(state: SetupWizardUiState, actions: SetupWizardActions = SetupWizardActions()) {
        compose.setContent { AetherPreview { SetupWizardContent(state, actions, logPath = "/data/…/setup.log") } }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-xhdpi")
    fun profileStepShowsEstimatesAndHonestDesktopNote() {
        var state by mutableStateOf(SetupWizardUiState(step = WizardStep.PROFILE, sizes = sizes, freeBytes = 40L shl 30))
        compose.setContent { AetherPreview { SetupWizardContent(state, SetupWizardActions(onSelectProfile = { state = state.copy(profile = it) })) } }
        // Schrittliste links mit allen 15 Schritten
        compose.onNodeWithText("Arch Linux einrichten").assertIsDisplayed()
        compose.onNodeWithText("Installation abschließen").assertIsDisplayed()
        compose.onNodeWithText("SCHRITT 7 VON 15").assertIsDisplayed()
        compose.onNodeWithContentDescription("Profil Developer").assertIsSelected()
        compose.onNodeWithContentDescription("Profil KDE Plasma Desktop").performClick()
        compose.onNodeWithContentDescription("Profil KDE Plasma Desktop").assertIsSelected()
        // Ehrlicher Hinweis: Plasma auf dem Gerät noch nicht getestet
        compose.onNodeWithText("noch nicht getestet", substring = true).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Download ", substring = true)[0].assertIsDisplayed()
        Screenshots.capture(compose, "wizard-profile-tablet")
    }

    @Test
    @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-xhdpi")
    fun profileNotFittingIsDisabledAndBlocks() {
        val estimateMinimal = sizes.estimate(InstallProfile.MINIMAL).requiredFreeBytes
        show(SetupWizardUiState(step = WizardStep.PROFILE, sizes = sizes, freeBytes = estimateMinimal + 1, profile = InstallProfile.DESKTOP))
        compose.onAllNodesWithText("Zu wenig Speicher")[0].assertIsDisplayed()
        compose.onNodeWithText("Weiter").assertIsNotEnabled()
        compose.onNodeWithText("Zu wenig freier Speicher für KDE Plasma Desktop.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "de-rDE-w700dp-h900dp-xhdpi")
    fun checkStepBlocksOnFailure() {
        val failing = CompatibilityReport(
            SetupWizardSamples.facts,
            listOf(CheckResult(CheckId.ABI, CheckStatus.FAIL, "Kein arm64-v8a", "Arch Linux ARM benötigt aarch64.")),
        )
        show(SetupWizardUiState(step = WizardStep.CPU, report = failing, runtime = RuntimeAvailability.Available))
        compose.onNodeWithText("Kein arm64-v8a").assertIsDisplayed()
        compose.onNodeWithText("Nicht erfüllt – Installation nicht möglich").assertIsDisplayed()
        compose.onNodeWithText("Weiter").assertIsNotEnabled()
        // Kompakt: Schrittzähler statt Liste
        compose.onNodeWithText("SCHRITT 4 VON 15").assertIsDisplayed()
        Screenshots.capture(compose, "wizard-cpu-fail-split")
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h860dp-port-xhdpi")
    fun userStepValidatesName() {
        var state by mutableStateOf(SetupWizardUiState(step = WizardStep.USER, sizes = sizes, freeBytes = 40L shl 30))
        compose.setContent {
            AetherPreview {
                SetupWizardContent(state, SetupWizardActions(onUserName = { state = state.copy(userName = it.lowercase().trim()) }))
            }
        }
        compose.onNodeWithText("Installation starten").assertIsNotEnabled()
        compose.onNodeWithText("Bitte die Eingaben prüfen.").assertIsDisplayed()
        compose.onNodeWithText("Benutzername").performTextInput("root")
        compose.onNodeWithText("„root“ ist ein Systemkonto.").assertIsDisplayed()
        state = state.copy(userName = "alex")
        compose.waitForIdle()
        compose.onNodeWithText("Installation starten").assertIsEnabled()
        Screenshots.capture(compose, "wizard-user-phone")
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h860dp-port-xhdpi")
    fun downloadShowsSpeedProgressAndCancel() {
        var cancelled = false
        show(SetupWizardSamples.installing(), SetupWizardActions(onCancel = { cancelled = true }))
        compose.onNodeWithText("SCHRITT 9 VON 15").assertIsDisplayed()
        compose.onNodeWithText("Läuft").assertIsDisplayed()
        compose.onNodeWithContentDescription("Download", substring = true).assertIsDisplayed()
        compose.onNodeWithText("/s", substring = true).assertIsDisplayed()
        compose.onNodeWithText("noch 1 min 14 s", substring = true).assertIsDisplayed()
        Screenshots.capture(compose, "wizard-download-phone")
        compose.onNodeWithText("Abbrechen").performClick()
        assertTrue(cancelled)
    }

    @Test
    @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-xhdpi")
    fun failedInstallOffersRetryAndConfirmedReset() {
        var resumed = false
        var reset = false
        show(
            SetupWizardSamples.installing(SetupStage.PACKAGES, SetupStatus.FAILED),
            SetupWizardActions(onResume = { resumed = true }, onReset = { reset = true }),
        )
        compose.onNodeWithText("Fehlgeschlagen bei", substring = true).assertIsDisplayed()
        compose.onNodeWithText("fehlgeschlagen").assertIsDisplayed()
        compose.onNodeWithText("Details anzeigen").performScrollTo().performClick()
        compose.onNodeWithText("Vollständiges Protokoll", substring = true).performScrollTo()
        compose.onNodeWithText("! Vorschau-Fehlerzeile").assertIsDisplayed()
        Screenshots.capture(compose, "wizard-failed-tablet")
        compose.onNodeWithText("Wiederholen").performClick()
        assertTrue(resumed)
        // Zurücksetzen nur nach Bestätigung
        compose.onNodeWithText("Zurücksetzen").performClick()
        compose.onNodeWithText("Installation zurücksetzen?").assertIsDisplayed()
        assertEquals(false, reset)
        compose.onAllNodesWithText("Zurücksetzen")[1].performClick()
        assertTrue(reset)
    }

    @Test
    @Config(qualifiers = "de-rDE-w1100dp-h760dp-land-xhdpi")
    fun completedInstallShowsVerificationAndFinish() {
        val base = SetupWizardSamples.installing(SetupStage.FINISH)
        val record = base.setup!!.record.copy(
            status = SetupStatus.COMPLETED,
            completedStages = SetupStage.entries.toSet(),
            currentStage = null,
            verification = listOf(VerificationOutcome("arch", "CPU-Architektur im Gast", true, "aarch64")),
        )
        var finished: String? = null
        show(
            base.copy(setup = base.setup.copy(record = record, running = false, verification = record.verification)),
            SetupWizardActions(onFinished = { finished = it }),
        )
        compose.onNodeWithText("SCHRITT 15 VON 15").assertIsDisplayed()
        compose.onNodeWithText("Abgeschlossen").assertIsDisplayed()
        compose.onNodeWithText("100 %").assertIsDisplayed()
        compose.onNodeWithText("CPU-Architektur im Gast").performScrollTo().assertIsDisplayed()
        Screenshots.capture(compose, "wizard-complete-split")
        compose.onNodeWithText("Fertig").performClick()
        assertEquals("vorschau", finished)
    }

    @Test
    fun incompleteRecordIsNeverShownAsComplete() {
        val state = SetupWizardSamples.installing(SetupStage.FINISH, SetupStatus.INTERRUPTED)
        assertEquals(false, state.installComplete)
        assertTrue(state.installResumable)
        assertEquals(WizardStep.FINISH, state.installStep)
        val allStagesButNotCompleted = state.copy(
            setup = state.setup!!.copy(record = state.setup.record.copy(completedStages = SetupStage.entries.toSet())),
        )
        assertEquals(false, allStagesButNotCompleted.installComplete)
    }

    @Test
    fun blockersFollowRealInputs() {
        val s = SetupWizardUiState(sizes = sizes)
        assertEquals(null, s.blocker)
        assertEquals("Prüfung noch nicht ausgeführt.", s.copy(step = WizardStep.DEVICE).blocker)
        assertEquals("Speicherplatz wird ermittelt …", s.copy(step = WizardStep.STORAGE).blocker)
        assertEquals(null, s.copy(step = WizardStep.STORAGE, freeBytes = 50L shl 30).blocker)
        val proot = s.copy(step = WizardStep.PROOT, report = SetupWizardSamples.report(), runtime = RuntimeAvailability.Unavailable("PRoot fehlt"))
        assertEquals("Dieses Gerät erfüllt eine zwingende Voraussetzung nicht.", proot.blocker)
        assertEquals(null, s.copy(step = WizardStep.USER, createUser = false).blocker)
        assertEquals(15, WizardStep.COUNT)
        assertEquals(WizardStep.PACMAN, WizardStep.of(SetupStage.PACMAN_INIT))
    }
}
