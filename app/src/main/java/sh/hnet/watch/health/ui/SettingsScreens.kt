package sh.hnet.watch.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.ConfirmationDialog
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.launch
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.Route
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.notice.Night
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.StrideMode
import java.util.Locale

/**
 * Zdrowie's settings (design SPEC §7.1, board HN12): few, each showing its value as it is; the one destructive
 * action last of the actions, asked first; then the app's name with the one sentence about privacy.
 */
@Composable
fun SettingsScreen(app: HealthApplication, store: HealthApplication.Store, sending: Boolean?, go: (Route) -> Unit, onForgotten: () -> Unit) {
    val profile = rememberProfile(store)
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var forgotten by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val goal = profile[ProfileNumber.GOAL_STEPS]
    val hours = profile[ProfileNumber.GOAL_HOURS]
    // "8 000 kroków, 450 kcal, 10 godz." (SPEC §7.1)
    val goals = stringResource(
        R.string.value_join,
        stringResource(
            R.string.value_join,
            Format.together(pluralStringResource(R.plurals.count_steps, goal, Format.number(goal, locale))),
            Format.kcal(profile.energyGoalKcal * Energy.CAL_PER_KCAL, locale, stringResource(R.string.unit_kcal)),
        ),
        Format.together(pluralStringResource(R.plurals.unit_hours, hours, hours)),
    )
    val stride = strideSummary(profile, locale)
    val phone = phoneSummary(store, sending, locale)
    HealthList(stringResource(R.string.button_settings)) { spec ->
        item { NavRow(stringResource(R.string.title_goals), spec, onClick = { go(Route.Goals) }, value = goals, icon = R.drawable.ic_flag) }
        item {
            // What the estimates need isn't all there: the row says so in its name (SPEC §3.2)
            NavRow(
                label = stringResource(if (profile.complete) R.string.title_profile else R.string.label_profile_incomplete),
                spec = spec,
                onClick = { go(Route.Profile()) },
                value = body(profile, locale)?.let { (height, weight) -> if (weight == null) height else stringResource(R.string.value_join, height, weight) },
                icon = R.drawable.ic_person,
            )
        }
        item { NavRow(stringResource(R.string.title_step_length), spec, onClick = { go(Route.StepLength) }, value = stride, icon = R.drawable.ic_straighten) }
        // What the watch tells of its own accord (design board HN12): the reminder at ten to an hour that doesn't
        // count yet, with the congratulation on the hour that then does; and the congratulations for goals, the
        // moment on screen and the notification. Turned off, the arcs still close and the day still blooms – that is
        // the day's picture, not a word put in
        item {
            SwitchRow(
                stringResource(R.string.label_move_reminder),
                profile.moveReminder,
                { on -> app.scope.launch { store.profile.setMoveReminder(on) } },
                spec,
                value = stringResource(R.string.desc_move_reminder),
            )
        }
        item { SwitchRow(stringResource(R.string.label_goal_congrats), profile.congratulations, { on -> app.scope.launch { store.profile.setCongratulations(on) } }, spec) }
        // Not in the design (owner, 21 Dec 2026): neither of the two at night, for whoever wears the watch then. The
        // night's hours stand under the name, written as the watch writes its time
        item {
            SwitchRow(
                stringResource(R.string.label_quiet_nights),
                profile.quietNights,
                { on -> app.scope.launch { store.profile.setQuietNights(on) } },
                spec,
                value = stringResource(R.string.value_time_range, Format.time(context, Night.FROM), Format.time(context, Night.UNTIL)),
            )
        }
        item { NavRow(stringResource(R.string.title_hr_interval), spec, onClick = { go(Route.HeartInterval) }, value = heartIntervalSummary(profile), icon = R.drawable.ic_favorite) }
        // What went to the phone, and the way to the switch that lets it (Settings › Telefon › "Dane o zdrowiu")
        item { NavRow(stringResource(R.string.label_phone), spec, onClick = { openPhoneSettings(context) }, value = phone, icon = R.drawable.ic_smartphone) }
        item {
            NavRow(
                label = stringResource(R.string.button_delete_all),
                spec = spec,
                onClick = { asking = true },
                icon = R.drawable.ic_delete,
                labelColor = MaterialTheme.colorScheme.error,
            )
        }
        item { NavRow(stringResource(R.string.title_about), spec, onClick = {}, value = stringResource(R.string.label_app_version, stringResource(R.string.app_health), version), icon = R.drawable.ic_info) }
        item { StaticLine(stringResource(R.string.msg_privacy), spec) }
    }
    AlertDialog(
        visible = asking,
        onDismissRequest = { asking = false },
        icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.title_delete_all), textAlign = TextAlign.Center) },
        text = { Text(stringResource(R.string.msg_delete_all), textAlign = TextAlign.Center) },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    asking = false
                    scope.launch { if (app.forgetAll()) forgotten = true else failed = true }
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            )
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { asking = false }) },
    )
    // Said, then Zdrowie opens on its empty day
    SuccessPopup(forgotten, stringResource(R.string.label_deleted)) {
        forgotten = false
        onForgotten()
    }
    // It couldn't be deleted: the sign of something gone wrong, no words (there is nothing the user could do about it)
    ConfirmationDialog(visible = failed, onDismissRequest = { failed = false }, text = null, colors = ConfirmationDialogDefaults.failureColors()) {
        ConfirmationDialogDefaults.GenericFailureIcon()
    }
}

/** The height and the weight for the profile's row, as far as they were said: both, one of them, or null for neither. */
private fun body(profile: ProfileValues, locale: Locale): Pair<String, String?>? {
    val height = profile[ProfileNumber.HEIGHT_CM].takeIf { it > 0 }?.let { Format.centimetres(it, locale) }
    val weight = profile[ProfileNumber.WEIGHT_G].takeIf { it > 0 }?.let { Format.kilograms(it, locale) }
    return when {
        height != null -> height to weight
        weight != null -> weight to null
        else -> null
    }
}

/**
 * The step length for the settings' row: the choice by its name, then the length in use – "Automatyczna, 77 cm"
 * (owner, 20 Dec 2026: the row said "ze wzrostu" under a chosen "Automatyczna" that hadn't measured yet).
 */
@Composable
fun strideSummary(profile: ProfileValues, locale: Locale): String = stringResource(
    R.string.value_join,
    stringResource(
        when (profile.strideMode) {
            StrideMode.AUTOMATIC -> R.string.option_stride_automatic
            StrideMode.ESTIMATED -> R.string.option_stride_estimated
            StrideMode.OWN -> R.string.option_stride_own
        },
    ),
    Format.together(Format.stride(profile.strideMm, locale)),
)
