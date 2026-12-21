package sh.hnet.watch.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Picker
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.rememberPickerState
import kotlinx.coroutines.launch
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.Route
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.Sex
import sh.hnet.watch.health.profile.Stride
import sh.hnet.watch.health.profile.StrideMode
import java.time.Year
import java.util.Locale

/** The profile as it is now, followed while the screen is on. */
@Composable
fun rememberProfile(store: HealthApplication.Store): ProfileValues {
    val profile by store.values.collectAsStateWithLifecycle()
    return profile
}

/**
 * The profile (design SPEC §3.5, board HK05): one list, each row its value or "Nie podano", in any order, nothing
 * forced. [onDone]: the first time Health opens it is put before the user with "Gotowe", which works at any time –
 * what is missing takes its defaults.
 */
@Composable
fun ProfileScreen(store: HealthApplication.Store, go: (Route) -> Unit, onDone: (() -> Unit)?) {
    val profile = rememberProfile(store)
    val locale = LocalConfiguration.current.locales[0]
    val unset = stringResource(R.string.value_not_set)
    val female = stringResource(R.string.option_female)
    val male = stringResource(R.string.option_male)
    HealthList(
        title = stringResource(R.string.title_profile),
        edgeButton = onDone?.let { done -> { EdgeButton(onClick = done) { FittedText(stringResource(R.string.button_done)) } } },
    ) { spec ->
        fun number(number: ProfileNumber, format: (Int) -> String) = profile[number].let { if (it == 0) unset else format(it) }
        item { NavRow(stringResource(R.string.label_height), spec, onClick = { go(Route.Number(ProfileNumber.HEIGHT_CM)) }, value = number(ProfileNumber.HEIGHT_CM) { Format.centimetres(it, locale) }) }
        item { NavRow(stringResource(R.string.label_weight), spec, onClick = { go(Route.Number(ProfileNumber.WEIGHT_G)) }, value = number(ProfileNumber.WEIGHT_G) { Format.kilograms(it, locale) }) }
        item { NavRow(stringResource(R.string.label_birth_year), spec, onClick = { go(Route.BirthYear) }, value = number(ProfileNumber.BIRTH_YEAR) { it.toString() }) }
        item {
            NavRow(
                label = stringResource(R.string.label_biological_sex),
                spec = spec,
                onClick = { go(Route.BiologicalSex) },
                value = when (profile.sex) {
                    Sex.FEMALE -> female
                    Sex.MALE -> male
                    else -> unset
                },
            )
        }
        item { NavRow(stringResource(R.string.label_body_fat), spec, onClick = { go(Route.Number(ProfileNumber.BODY_FAT_PERCENT)) }, value = number(ProfileNumber.BODY_FAT_PERCENT) { Format.percent(it, locale) }) }
    }
}

/**
 * How a number of the profile, or a goal, is edited with the stepper (design SPEC §3.5): the stepper counts whole
 * steps of [unit] – the height's centimetres, the weight's half kilograms, the steps goal's five hundreds.
 * [start]: where the stepper stands for a value not said yet; [icon]: the symbol of what is being set, on the
 * stepper's button.
 */
private class Editing(val title: Int, val unit: Int, val start: Int, val icon: Int)

private fun editing(number: ProfileNumber): Editing = when (number) {
    ProfileNumber.HEIGHT_CM -> Editing(R.string.label_height, 1, Stride.DEFAULT_HEIGHT_CM, R.drawable.ic_height)
    ProfileNumber.WEIGHT_G -> Editing(R.string.label_weight, 500, DEFAULT_WEIGHT_G, R.drawable.ic_monitor_weight)
    ProfileNumber.BODY_FAT_PERCENT -> Editing(R.string.label_body_fat, 1, 0, R.drawable.ic_body_fat)
    ProfileNumber.STRIDE_MM -> Editing(R.string.title_step_length, 10, 0, R.drawable.ic_straighten)
    ProfileNumber.GOAL_STEPS -> Editing(R.string.label_steps, 500, ProfileNumber.GOAL_STEPS.unset, R.drawable.ic_footprint)
    ProfileNumber.GOAL_HOURS -> Editing(R.string.label_on_the_move, 1, ProfileNumber.GOAL_HOURS.unset, R.drawable.ic_directions_walk)
    // Its start is the goal in use: one not chosen yet follows the steps goal
    ProfileNumber.GOAL_ENERGY_KCAL -> Editing(R.string.label_energy, Energy.GOAL_STEP_KCAL, 0, R.drawable.ic_local_fire_department)
    // The year has its own editor, a picker
    ProfileNumber.BIRTH_YEAR -> Editing(R.string.label_birth_year, 1, 0, R.drawable.ic_person)
}

/**
 * The stepper of one number (design SPEC §3.5; owner, 20 Dec 2026: the stepper stays, with something to confirm
 * with). The value is set when the button in the middle is tapped, and [onDone] leaves; a swipe to the right leaves
 * it as it was. The body fat alone can be taken back: below its range the stepper says "Nie podano". A step length
 * opens on the one in use and, confirmed, is a typed one.
 */
@Composable
fun NumberScreen(app: HealthApplication, store: HealthApplication.Store, number: ProfileNumber, onDone: () -> Unit) {
    val profile = rememberProfile(store)
    val locale = LocalConfiguration.current.locales[0]
    val editing = remember(number) { editing(number) }
    val range = remember(number) { number.range(Year.now().value) }
    // The body fat's lowest position, one below its range, is "not said"
    val optional = number == ProfileNumber.BODY_FAT_PERCENT
    val steps = (range.first / editing.unit - if (optional) 1 else 0)..(range.last / editing.unit)
    // Where the stepper opens: the value set; else, for the step length, the one in use; else the start
    val opening = remember(number) {
        val set = profile[number]
        when {
            set != 0 -> set
            number == ProfileNumber.STRIDE_MM -> profile.strideMm
            number == ProfileNumber.GOAL_ENERGY_KCAL -> profile.energyGoalKcal
            else -> editing.start
        }
    }
    var step by remember(number) { mutableIntStateOf(((opening + editing.unit / 2) / editing.unit).coerceIn(steps.first, steps.last)) }
    val value = if (optional && step == steps.first) 0 else step * editing.unit
    StepperScreen(
        title = stringResource(editing.title),
        step = step,
        steps = steps,
        // The hours with their unit, which the language counts
        value = when (number) {
            ProfileNumber.GOAL_HOURS -> pluralStringResource(R.plurals.unit_hours, value, value)
            ProfileNumber.GOAL_ENERGY_KCAL -> Format.kcal(value * Energy.CAL_PER_KCAL, locale, stringResource(R.string.unit_kcal))
            else -> shown(number, value, locale) ?: stringResource(R.string.value_not_set)
        },
        onStep = { step = it },
        onDone = {
            // Written by the app's own job: it is finished even as the screen leaves
            profile.confirmed(number, value)?.let { confirmed -> app.scope.launch { store.profile.set(number, confirmed.toLong()) } }
            onDone()
        },
        icon = editing.icon,
        // A goal in its measure's color, as its icon is everywhere; the profile's numbers belong to no measure
        iconTint = when (number) {
            ProfileNumber.GOAL_STEPS -> colorResource(R.color.health_steps)
            ProfileNumber.GOAL_HOURS -> colorResource(R.color.health_move)
            ProfileNumber.GOAL_ENERGY_KCAL -> colorResource(R.color.health_energy)
            else -> Color.Unspecified
        },
    )
}

/** What the stepper's button says for [value], with its unit; null for "not said". */
private fun shown(number: ProfileNumber, value: Int, locale: Locale): String? = when {
    value == 0 -> null
    number == ProfileNumber.HEIGHT_CM -> Format.centimetres(value, locale)
    number == ProfileNumber.WEIGHT_G -> Format.kilograms(value, locale)
    number == ProfileNumber.STRIDE_MM -> Format.stride(value, locale)
    number == ProfileNumber.BODY_FAT_PERCENT -> Format.percent(value, locale)
    else -> Format.number(value, locale)
}

/** The year of birth (design SPEC §3.5): Wear's picker, one column, with "Gotowe" – a stepper would take forty turns. */
@Composable
fun BirthYearScreen(app: HealthApplication, store: HealthApplication.Store, onDone: () -> Unit) {
    val profile = rememberProfile(store)
    val years = remember { ProfileNumber.BIRTH_YEAR.range(Year.now().value) }
    val opening = remember { (profile[ProfileNumber.BIRTH_YEAR].takeIf { it in years } ?: (Year.now().value - DEFAULT_AGE)).coerceIn(years.first, years.last) }
    val state = rememberPickerState(initialNumberOfOptions = years.count(), initiallySelectedIndex = opening - years.first, shouldRepeatOptions = false)
    val title = stringResource(R.string.label_birth_year)
    ScreenScaffold(modifier = Modifier.background(MaterialTheme.colorScheme.background)) { padding ->
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1)
                Picker(state = state, contentDescription = { title }, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                    // The picker fades the years around the chosen one by itself
                    Text((years.first + index).toString(), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
                }
                Spacer(Modifier.height(EDGE_BUTTON))
            }
            EdgeButton(
                onClick = {
                    val year = years.first + state.selectedOptionIndex
                    app.scope.launch { store.profile.set(ProfileNumber.BIRTH_YEAR, year.toLong()) }
                    onDone()
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) { FittedText(stringResource(R.string.button_done)) }
        }
    }
}

/** "Płeć biologiczna" (design SPEC §3.5; named as it is: the energy's formulas ask for it): two choices; the choice saves and goes back. */
@Composable
fun BiologicalSexScreen(app: HealthApplication, store: HealthApplication.Store, onDone: () -> Unit) {
    val profile = rememberProfile(store)
    val female = stringResource(R.string.option_female)
    val male = stringResource(R.string.option_male)
    HealthList(stringResource(R.string.label_biological_sex)) { spec ->
        fun choose(sex: String) {
            app.scope.launch { store.profile.setSex(sex) }
            onDone()
        }
        item { RadioRow(female, profile.sex == Sex.FEMALE, { choose(Sex.FEMALE) }, spec) }
        item { RadioRow(male, profile.sex == Sex.MALE, { choose(Sex.MALE) }, spec) }
    }
}

/** The goals (design SPEC §3.5), in the order of the day's measures: steps, energy, hours on the move. */
@Composable
fun GoalsScreen(store: HealthApplication.Store, go: (Route) -> Unit) {
    val profile = rememberProfile(store)
    val locale = LocalConfiguration.current.locales[0]
    val steps = colorResource(R.color.health_steps)
    HealthList(stringResource(R.string.title_goals)) { spec ->
        item {
            NavRow(
                label = stringResource(R.string.label_steps),
                spec = spec,
                onClick = { go(Route.Number(ProfileNumber.GOAL_STEPS)) },
                value = Format.number(profile[ProfileNumber.GOAL_STEPS], locale),
                icon = R.drawable.ic_footprint,
                iconTint = steps,
            )
        }
        item {
            NavRow(
                label = stringResource(R.string.label_energy),
                spec = spec,
                onClick = { go(Route.Number(ProfileNumber.GOAL_ENERGY_KCAL)) },
                value = Format.kcal(profile.energyGoalKcal * Energy.CAL_PER_KCAL, locale, stringResource(R.string.unit_kcal)),
                icon = R.drawable.ic_local_fire_department,
                iconTint = colorResource(R.color.health_energy),
            )
        }
        item {
            val hours = profile[ProfileNumber.GOAL_HOURS]
            NavRow(
                label = stringResource(R.string.label_on_the_move),
                spec = spec,
                onClick = { go(Route.Number(ProfileNumber.GOAL_HOURS)) },
                value = pluralStringResource(R.plurals.unit_hours, hours, hours),
                icon = R.drawable.ic_directions_walk,
                iconTint = colorResource(R.color.health_move),
            )
        }
    }
}

/**
 * The step length (owner, 20 Dec 2026 – in place of the design's value, switch and "Wpisz własną", which mixed a
 * value, a setting and an action): one of three is chosen, and each says what it gives.
 *
 * - "Automatyczna": measured with GPS. Until there is a measurement the estimate stands in; "Kalibracja…" while the
 *   watch has GPS on to measure; "Lokalizacja wyłączona" when it can't.
 * - "Szacowana": from the height.
 * - "Własna": a tap opens the stepper, and its confirmed value is the choice.
 */
@Composable
fun StepLengthScreen(app: HealthApplication, store: HealthApplication.Store, onType: () -> Unit) {
    val profile = rememberProfile(store)
    val calibrating by store.calibration.calibrating.collectAsStateWithLifecycle()
    val locationOn by store.calibration.locationOn.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val mode = profile.strideMode
    val measured = profile.measuredStrideMm.takeIf { it in Stride.RANGE_MM }
    val automatic = when {
        calibrating -> stringResource(R.string.label_calibrating)
        !locationOn -> stringResource(R.string.label_location_off)
        measured != null -> stringResource(R.string.value_labelled, stringResource(R.string.hint_stride_gps), Format.stride(measured, locale))
        else -> stringResource(R.string.hint_stride_gps)
    }
    val estimated = stringResource(R.string.value_labelled, stringResource(R.string.source_height), Format.stride(profile.estimatedStrideMm, locale))
    val own = profile[ProfileNumber.STRIDE_MM].takeIf { mode == StrideMode.OWN }?.let { Format.stride(it, locale) }
    val automaticLabel = stringResource(R.string.option_stride_automatic)
    val estimatedLabel = stringResource(R.string.option_stride_estimated)
    val ownLabel = stringResource(R.string.option_stride_own)
    HealthList(stringResource(R.string.title_step_length)) { spec ->
        item { RadioRow(automaticLabel, mode == StrideMode.AUTOMATIC, { app.scope.launch { store.profile.setStrideMode(StrideMode.AUTOMATIC) } }, spec, value = automatic) }
        item { RadioRow(estimatedLabel, mode == StrideMode.ESTIMATED, { app.scope.launch { store.profile.setStrideMode(StrideMode.ESTIMATED) } }, spec, value = estimated) }
        // Chosen by confirming a value in the stepper; chosen already, the tap opens it to change the value
        item { RadioRow(ownLabel, mode == StrideMode.OWN, onType, spec, value = own) }
    }
}

private const val DEFAULT_WEIGHT_G = 70_000
private const val DEFAULT_AGE = 40
/** The room the edge button takes at the screen's bottom: Wear's small one, 56 dp with 3 dp around it. */
private val EDGE_BUTTON = 62.dp
