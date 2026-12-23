package sh.hnet.watch.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R

/** Trening's settings (design SPEC §7.2, revision 6). */
@Composable
fun WorkoutSettingsScreen(app: HealthApplication, store: HealthApplication.Store) {
    val profile = rememberProfile(store)
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    HealthList(stringResource(R.string.button_settings)) { spec ->
        item {
            SwitchRow(
                stringResource(R.string.label_auto_pause),
                profile.autoPause,
                { on -> app.scope.launch { store.profile.setAutoPause(on) } },
                spec,
                value = stringResource(R.string.summary_auto_pause_kinds),
            )
        }
        item { NavRow(stringResource(R.string.title_about), spec, onClick = {}, value = stringResource(R.string.label_app_version, stringResource(R.string.app_workout), version), icon = R.drawable.ic_info) }
    }
}
