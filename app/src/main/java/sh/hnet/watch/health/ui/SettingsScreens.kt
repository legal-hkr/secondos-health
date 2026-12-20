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
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.StrideSource
import java.util.Locale

/**
 * Zdrowie's settings (design SPEC §7.1, board HK12): few, each showing its value as it is; the one destructive
 * action last of the actions, asked first; then the app's name with the one sentence about privacy. "Telefon" comes
 * with sending to the phone.
 */
@Composable
fun SettingsScreen(app: HealthApplication, store: HealthApplication.Store, moment: Moment, go: (Route) -> Unit, onForgotten: () -> Unit) {
    val profile = rememberProfile(store)
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var forgotten by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val goal = profile[ProfileNumber.GOAL_STEPS]
    val goals = pluralStringResource(R.plurals.count_steps, goal, Format.number(goal, locale))
    val stride = stringResource(R.string.value_join, Format.stride(profile.strideMm, locale), strideSource(profile, moment, locale, inline = true))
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
 * Where the step length in use came from (design SPEC §3.5): "Ze wzrostu", "Z GPS: 12 gru" – the day it was
 * measured, "dziś" for today's –, "Wpisana". [inline]: after a comma, in a row's value ("74 cm, z GPS: 12 gru").
 */
@Composable
fun strideSource(profile: ProfileValues, moment: Moment, locale: Locale, inline: Boolean): String = when (profile.strideSource) {
    StrideSource.HEIGHT -> stringResource(if (inline) R.string.source_height_inline else R.string.source_height)
    StrideSource.TYPED -> stringResource(if (inline) R.string.source_typed_inline else R.string.source_typed)
    StrideSource.GPS -> stringResource(
        if (inline) R.string.source_gps_inline else R.string.source_gps,
        if (profile.measuredStrideDay == moment.day) stringResource(R.string.date_today) else Format.dayOfMonth(profile.measuredStrideDay, locale),
    )
}
