package sh.hnet.watch.health

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.watch.health.ui.HealthTheme

/**
 * Zdrowie (design SPEC §3): the day, the measures, their settings. While it is on screen the steps are brought as
 * they are made.
 */
class HealthActivity : ComponentActivity() {
    private val navigation: Navigation by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HealthApplication
        // The first screen is known once the storage is open: the profile is put before the user the first time (SPEC §3.5)
        if (navigation.backStack.isEmpty()) {
            lifecycleScope.launch {
                val asked = app.stores.filterNotNull().first().profile.now().asked
                if (navigation.backStack.isEmpty()) {
                    navigation.backStack.add(Route.Day)
                    if (!asked) navigation.backStack.add(Route.Profile(first = true))
                }
            }
        }
        setContent {
            HealthTheme { HealthNav(navigation, app, onFinish = ::finish) }
        }
    }

    /** Opened again while it was still there – from the app list, after the crown had left it: it starts anew (owner's D126). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navigation.startAnew()
    }

    override fun onStart() {
        super.onStart()
        (application as HealthApplication).watch()
    }

    override fun onStop() {
        (application as HealthApplication).unwatch()
        super.onStop()
    }
}

/** Health's back stack, kept while the activity is recreated for a configuration change. */
class Navigation : ViewModel() {
    val backStack = mutableStateListOf<Route>()

    /**
     * Counted up whenever Zdrowie is to start anew: opened again (owner's D126: always at the picture, wherever it
     * was left), or everything deleted. The first screen shows its picture then, its lists at their tops.
     */
    var starts by mutableIntStateOf(0)
        private set

    /**
     * Back to the first screen, and [starts] counted up. The profile's first showing stays on top of it: it is there
     * until it is left (SPEC §3.5).
     */
    fun startAnew() {
        while (backStack.size > 1 && backStack.last() != Route.Profile(first = true)) backStack.removeAt(backStack.lastIndex)
        starts++
    }
}
