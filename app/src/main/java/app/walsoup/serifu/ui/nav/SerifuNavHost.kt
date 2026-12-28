package app.walsoup.serifu.ui.nav

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.serifu.core.Tuning
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.ui.book.BookLibraryScreen
import app.walsoup.serifu.ui.book.BookReaderScreen
import app.walsoup.serifu.ui.home.HomeScreen
import app.walsoup.serifu.ui.home.HomeViewModel
import app.walsoup.serifu.ui.onboarding.OnboardingScreen
import app.walsoup.serifu.ui.settings.AboutScreen
import app.walsoup.serifu.ui.settings.BehaviourScreen
import app.walsoup.serifu.ui.settings.DebugScreen
import app.walsoup.serifu.ui.settings.EngineScreen
import app.walsoup.serifu.ui.settings.LanguagesScreen
import app.walsoup.serifu.ui.settings.LetteringScreen
import app.walsoup.serifu.ui.settings.ReadersScreen

object Routes {
    const val Home = "home"
    const val Onboarding = "onboarding/{step}"
    const val Languages = "settings/languages"
    const val Readers = "settings/readers"
    const val Lettering = "settings/lettering"
    const val Behaviour = "settings/behaviour"
    const val Engine = "settings/engine"
    const val Debug = "settings/debug"
    const val About = "about"
    const val Book = "book"
    const val BookReader = "book/{id}"

    fun onboarding(step: Int) = "onboarding/$step"
    fun bookReader(id: String) = "book/$id"

    fun start(onboardingDone: Boolean): String = if (onboardingDone) Home else onboarding(1)

    fun allows(route: String): Boolean {
        if (route in ALLOWED) return true
        if (route.startsWith("book/")) {
            val id = route.removePrefix("book/")
            return id.isNotBlank() && '/' !in id
        }
        if (!route.startsWith("onboarding/")) return false
        val step = route.removePrefix("onboarding/").toIntOrNull() ?: return false
        return step in 1..Tuning.ONBOARDING_STEPS && route == onboarding(step)
    }

    fun allowed(route: String?): String? = route?.takeIf { allows(it) }

    private val ALLOWED = setOf(Home, Languages, Readers, Lettering, Behaviour, Engine, Debug, About, Book)
}

@Composable
fun SerifuNavHost(
    onboardingDone: Boolean,
    pendingRoute: String? = null,
    onConsumePendingRoute: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val activity = context as ComponentActivity
    val viewModel: HomeViewModel = viewModel(viewModelStoreOwner = activity) {
        HomeViewModel(app.settingsRepository)
    }
    val nav = rememberNavController()
    // Finishing onboarding flips the flag while this graph is on screen. A new start
    // destination would rebuild the graph under the navigation to Home.
    val startDestination = rememberSaveable { Routes.start(onboardingDone) }
    LaunchedEffect(pendingRoute) {
        val route = pendingRoute
        if (route.isNullOrBlank()) return@LaunchedEffect
        onConsumePendingRoute()
        if (!Routes.allows(route)) return@LaunchedEffect
        val known = try {
            if (route.startsWith("onboarding/")) {
                nav.graph.findNode(Routes.Onboarding) != null
            } else {
                nav.graph.findNode(route) != null
            }
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("SerifuNav", "Rejected navigation route", e)
            false
        }
        if (!known) return@LaunchedEffect
        try {
            nav.navigate(route) {
                launchSingleTop = true
            }
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("SerifuNav", "Rejected navigation route", e)
        }
    }
    val navSpec = tween<IntOffset>(280, easing = FastOutSlowInEasing)
    // Seekable predictive back already receives curved progress from the platform gesture, so scrub linearly.
    val predictiveNavSpec = tween<IntOffset>(280, easing = LinearEasing)
    NavHost(
        navController = nav,
        startDestination = startDestination,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        enterTransition = {
            slideInHorizontally(animationSpec = navSpec) { it }
        },
        exitTransition = {
            slideOutHorizontally(animationSpec = navSpec) { -it / 4 }
        },
        popEnterTransition = {
            slideInHorizontally(animationSpec = navSpec) { -it / 4 }
        },
        popExitTransition = {
            slideOutHorizontally(animationSpec = navSpec) { it }
        },
        predictivePopEnterTransition = {
            slideInHorizontally(animationSpec = predictiveNavSpec) { -it / 4 }
        },
        predictivePopExitTransition = {
            slideOutHorizontally(animationSpec = predictiveNavSpec) { it }
        },
    ) {
        composable(Routes.Home) { entry ->
            HomeScreen(viewModel) { route -> nav.openFrom(entry, route) }
        }
        composable(
            route = Routes.Onboarding,
            arguments = listOf(navArgument("step") { type = NavType.IntType }),
        ) { entry ->
            OnboardingScreen(
                step = entry.arguments?.getInt("step") ?: 1,
                viewModel = viewModel,
                onStep = { step -> nav.openFrom(entry, Routes.onboarding(step)) },
                onBack = { nav.popSafely() },
                onHome = {
                    nav.navigate(Routes.Home) {
                        popUpTo(nav.graph.id) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.Languages) { entry ->
            LanguagesScreen(
                viewModel = viewModel,
                onBack = { nav.popSafely() },
                onOpenEngine = { nav.openFrom(entry, Routes.Engine) },
            )
        }
        composable(Routes.Readers) { ReadersScreen(viewModel) { nav.popSafely() } }
        composable(Routes.Lettering) { LetteringScreen(viewModel) { nav.popSafely() } }
        composable(Routes.Behaviour) { BehaviourScreen(viewModel) { nav.popSafely() } }
        composable(Routes.Engine) { entry ->
            EngineScreen(
                viewModel = viewModel,
                onBack = { nav.popSafely() },
                onOpenLanguages = { nav.openFrom(entry, Routes.Languages) },
            )
        }
        composable(Routes.Debug) { DebugScreen(viewModel) { nav.popSafely() } }
        composable(Routes.About) { AboutScreen { nav.popSafely() } }
        composable(Routes.Book) { entry ->
            BookLibraryScreen(
                onBack = { nav.popSafely() },
                onOpenBook = { id -> nav.openFrom(entry, Routes.bookReader(id)) },
            )
        }
        composable(
            route = Routes.BookReader,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            BookReaderScreen(
                bookId = id,
                onBack = { nav.popSafely() },
            )
        }
    }
}

/**
 * Opens [route] for the screen behind [entry], but only while that screen is on top: a second
 * tap lands while the next one is still sliding in and would open it twice. Engine and
 * Languages link to each other, so going to the screen just left is a step back.
 */
private fun NavController.openFrom(entry: NavBackStackEntry, route: String) {
    if (currentBackStackEntry?.id != entry.id) return
    if (previousBackStackEntry?.destination?.route == route) popBackStack() else navigate(route)
}

private fun NavController.popSafely() {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
        popBackStack()
    }
}
