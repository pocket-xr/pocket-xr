package com.hayeco.flipspaces.platform.helper

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.SendLogs
import com.hayeco.flipspaces.core.shell.HelperNextStep
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.HelperTour
import com.hayeco.flipspaces.core.shell.PairingCode
import com.hayeco.flipspaces.core.shell.PairingStep
import com.hayeco.flipspaces.core.shell.ShellBackend
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.ui.ButtonPair
import com.hayeco.flipspaces.ui.CardText
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import com.hayeco.flipspaces.ui.GlassButton
import com.hayeco.flipspaces.ui.GlassCard
import com.hayeco.flipspaces.ui.Group
import com.hayeco.flipspaces.ui.LitButton
import com.hayeco.flipspaces.ui.NavRow
import com.hayeco.flipspaces.ui.ProblemCard
import com.hayeco.flipspaces.ui.SettingsPage
import com.hayeco.flipspaces.ui.Small
import com.hayeco.flipspaces.ui.StatusLine
import com.hayeco.flipspaces.ui.StepLine
import com.hayeco.flipspaces.ui.Surface

/**
 * Unreleased (built-in shell helper, stage 1): the setup screen, reached from [BuiltInShell.requestPermission] and
 * Settings' "Pocket XR helper" row. Stage 2: Shizuku is a secondary choice for someone who already uses it.
 * Unreleased (built-in helper, stage 2, Mike on a Flip 7): one button that does the next missing step itself
 * ([HelperSetup]); the steps show as ticks only while something is missing, and once the helper runs the screen just
 * says Ready. A back arrow at the top, as the other screens have.
 */
class ShellHelperActivity : ComponentActivity() {
    private val tag = "FlipSpaces/ShellHelper"
    private var usingHelper by mutableStateOf(true)

    /** Bumped on each return, so the settings read by [HelperSetup.facts] are read again. */
    private var asked by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        usingHelper = ShellAccess.builtIn(this)
        setContent {
            FlipSpacesTheme {
                val status by BuiltInShell.statusFlow.collectAsStateWithLifecycle()
                val problem by BuiltInShell.problem.collectAsStateWithLifecycle()
                val pairing by AdbPairing.step.collectAsStateWithLifecycle()
                val codeClosed by AdbPairing.codeClosed.collectAsStateWithLifecycle()
                val facts = remember(asked, status) { HelperSetup.facts(this@ShellHelperActivity).copy(status = status) }
                SettingsPage(stringResource(R.string.shell_helper_title), onBack = { finish() }) {
                    item { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { Body(facts, problem, pairing, codeClosed) } }
                }
            }
        }
        // The banners' "Set up helper": carry on at once (only on a fresh open, not after a rotation).
        if (savedInstanceState == null) goIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        goIfAsked(intent)
    }

    private fun goIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(HelperSetup.EXTRA_GO, false) != true) return
        intent.removeExtra(HelperSetup.EXTRA_GO)
        Log.i(tag, "setup screen opened to carry on")
        next()
    }

    override fun onResume() {
        super.onResume()
        BuiltInShell.refresh(this)
        BuiltInShell.pullLog()
        // Stage 2: the choice can change elsewhere (or be made on first use), so it is read again on each return.
        usingHelper = ShellAccess.builtIn(this)
        asked++
        // Back here with the helper running: the "paired, starting" notification has done its job.
        if (BuiltInShell.helperStatus(this) == HelperStatus.RUNNING) AdbPairing.end(this)
    }

    override fun onDestroy() {
        // Closed for good (Back): nothing is waiting on Settings any more. Not on a rotation.
        if (isFinishing && !isChangingConfigurations) HelperSetup.stopWatching("setup screen closed")
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != NOTIFICATION_REQUEST) return
        Log.i(tag, "notification permission: ${if (grantResults.firstOrNull() == 0) "allowed" else "not allowed"}; carrying on")
        HelperSetup.go(this, "setup screen")
    }

    /** The one button. */
    private fun next() {
        if (HelperSetup.askFirst(this, NOTIFICATION_REQUEST)) return
        HelperSetup.go(this, "setup screen")
    }

    @Composable
    private fun Body(facts: HelperTour.Facts, problem: String?, pairing: PairingStep, codeClosed: Boolean) {
        val codeInApp = HelperSetup.codeInApp(this)
        val step = HelperNextStep.next(facts)
        // Stage 2: with Shizuku chosen, say so first, with the way back to the helper.
        if (!usingHelper) {
            GlassCard(Surface.ASKS) {
                CardText(null, stringResource(R.string.shell_helper_using_shizuku))
                GlassButton(stringResource(R.string.shell_helper_use_helper), Modifier.fillMaxWidth()) { choose(ShellBackend.BUILT_IN) }
            }
        }
        // On a phone: they came back with the code, and Settings had closed it. First, as the button below only repeats it.
        if (codeClosed && !codeInApp && step == HelperNextStep.Step.PAIR) {
            GlassCard(Surface.ASKS) { CardText(null, stringResource(R.string.helper_setup_code_closed)) }
        }
        if (step == HelperNextStep.Step.READY) {
            GlassCard {
                StatusLine(stringResource(R.string.helper_setup_ready), true)
                CardText(null, stringResource(if (codeInApp) R.string.helper_setup_xr_after_restart else R.string.helper_setup_after_restart))
            }
        } else {
            GlassCard {
                StatusLine(stringResource(statusText(facts.status)), false)
                CardText(null, stringResource(R.string.helper_setup_intro))
                if (HelperNextStep.showSteps(facts)) Checklist(facts)
                if (codeInApp && pairing.asksForCode) {
                    // The box below asks for the code now; this only brings Settings back if it was closed.
                    GlassButton(stringResource(R.string.core_settings_home), Modifier.fillMaxWidth()) { HelperSetup.openWirelessDebugging(this@ShellHelperActivity) }
                } else HelperNextStep.button(facts)?.let { button ->
                    LitButton(stringResource(HelperSetup.buttonText(button)), Modifier.fillMaxWidth(), enabled = HelperNextStep.enabled(facts)) { next() }
                }
                HelperSetup.hintText(HelperNextStep.hint(step, facts), codeInApp)?.let { Small(stringResource(it)) }
                if (step == HelperNextStep.Step.START) Small(stringResource(R.string.helper_setup_next_start))
                // Pairing by hand when a paired phone no longer lets Pocket XR in (its pairing was cleared in Settings).
                if (HelperNextStep.canPairAgain(facts)) {
                    GlassButton(stringResource(R.string.helper_setup_pair_again), Modifier.fillMaxWidth()) { HelperSetup.pairAgain(this@ShellHelperActivity) }
                }
            }
        }
        // Android XR: Settings is open beside this screen, so its code is typed here (suggested by Jinx-IV).
        if (codeInApp && step != HelperNextStep.Step.READY) {
            if (pairing.asksForCode) CodeCard(pairing)
            else if (pairing == PairingStep.TIMED_OUT) GlassCard(Surface.ASKS) { CardText(null, stringResource(R.string.helper_setup_notif_timeout)) }
        }
        if (problem != null) ProblemCard(stringResource(R.string.shell_helper_problem), problem)
        Group(null, stringResource(R.string.shell_helper_tried)) {
            row { NavRow(R.drawable.ic_set_send, stringResource(R.string.shell_helper_send_logs)) { SendLogs.send(this@ShellHelperActivity, this@ShellHelperActivity) } }
            if (facts.status != HelperStatus.NOT_PAIRED) row {
                ButtonPair(Modifier.padding(12.dp)) {
                    if (facts.status == HelperStatus.RUNNING) {
                        GlassButton(stringResource(R.string.shell_helper_stop), Modifier.weight(1f).fillMaxHeight()) { BuiltInShell.stop(this@ShellHelperActivity) }
                    }
                    GlassButton(stringResource(R.string.shell_helper_forget), Modifier.weight(1f).fillMaxHeight()) { BuiltInShell.forget(this@ShellHelperActivity) }
                }
            }
            // Stage 2: Shizuku is the secondary choice, last, for someone who already has it set up.
            if (usingHelper) row {
                NavRow(R.drawable.ic_settings_sliders, stringResource(R.string.shell_helper_use_shizuku), stringResource(R.string.shell_helper_shizuku_hint)) { choose(ShellBackend.SHIZUKU) }
            }
        }
    }

    /** The 6 digits Settings shows, typed here. The button lights once they are all there and Settings is showing a code. */
    @Composable
    private fun CodeCard(pairing: PairingStep) {
        var code by rememberSaveable { mutableStateOf("") }
        val send = {
            if (pairing.canSend(code)) {
                AdbPairing.reply(this@ShellHelperActivity, code) {}
                // A wrong code is no use again: Settings shows a new one.
                code = ""
            }
        }
        GlassCard(Surface.ASKS) {
            OutlinedTextField(
                value = code,
                onValueChange = { typed -> code = typed.filter { it in '0'..'9' }.take(PairingCode.LENGTH) },
                modifier = Modifier.fillMaxWidth(),
                enabled = pairing != PairingStep.PAIRING,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                label = { Text(stringResource(R.string.shell_helper_notif_code_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { send() }),
            )
            LitButton(stringResource(R.string.helper_setup_button_pair), Modifier.fillMaxWidth(), enabled = pairing.canSend(code)) { send() }
            Small(
                stringResource(
                    when (pairing) {
                        PairingStep.PAIRING -> R.string.shell_helper_notif_pairing
                        PairingStep.NOT_A_CODE -> R.string.shell_helper_notif_bad_code
                        PairingStep.READY_FOR_CODE -> R.string.helper_setup_xr_code_ready
                        else -> R.string.helper_setup_xr_code_waiting
                    },
                ),
            )
        }
    }

    /** What is done and what is missing: the button does the missing one. */
    @Composable
    private fun Checklist(facts: HelperTour.Facts) {
        Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(
                HelperTour.Step.DEVELOPER_OPTIONS to R.string.helper_setup_check_developer,
                HelperTour.Step.WIRELESS_DEBUGGING to R.string.helper_setup_check_wireless,
                HelperTour.Step.PAIR to R.string.helper_setup_check_paired,
            ).forEachIndexed { i, (step, words) -> StepLine(i + 1, stringResource(words), HelperTour.done(step, facts)) }
        }
    }

    private fun choose(backend: ShellBackend) {
        ShellAccess.choose(this, backend)
        usingHelper = backend == ShellBackend.BUILT_IN
    }

    private fun statusText(status: HelperStatus): Int = when (status) {
        HelperStatus.NOT_PAIRED -> R.string.helper_setup_status_not_paired
        HelperStatus.STOPPED -> R.string.helper_setup_status_stopped
        HelperStatus.STARTING -> R.string.helper_setup_status_starting
        HelperStatus.RUNNING -> R.string.helper_setup_ready
    }

    private companion object {
        const val NOTIFICATION_REQUEST = 4109
    }
}
