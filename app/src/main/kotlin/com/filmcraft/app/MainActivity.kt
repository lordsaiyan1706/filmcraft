package com.filmcraft.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.filmcraft.app.audit.AuditScreen
import com.filmcraft.app.camera.CameraScreen
import androidx.activity.viewModels
import com.filmcraft.app.camera.CameraViewModel
import com.filmcraft.app.settings.SettingsScreen
import com.filmcraft.app.gallery.GalleryScreen
import com.filmcraft.app.gallery.PhotoScreen
import android.net.Uri
import com.filmcraft.app.recipes.RecipeLibraryScreen
import com.filmcraft.app.validation.ValidationScreen
import com.filmcraft.app.onboarding.OnboardingScreen
import com.filmcraft.storage.SettingsRepository
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.design.FilmCraftTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** A recipe link (noira://r/...) this activity was opened with, until the user answers. */
    private val recipeLink = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeLink(intent)
        setContent {
            FilmCraftTheme {
                val link by recipeLink.collectAsStateWithLifecycle()
                App(link, onLinkHandled = { recipeLink.value = null })
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        takeLink(intent)
    }

    /** The same camera ViewModel the screens use (activity-scoped). */
    private val cameraVm: CameraViewModel by viewModels()

    /**
     * Volume buttons are the shutter while the camera is showing (the default, as in camera apps;
     * Settings can return them to volume). The camera key, where a phone has one, always is.
     * One press = one photo: key repeats while held are ignored, and the key-up is swallowed too
     * so the volume does not change.
     */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (isShutterKey(keyCode)) {
            if (event.repeatCount == 0) cameraVm.hardwareShutter()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean =
        if (isShutterKey(keyCode)) true else super.onKeyUp(keyCode, event)

    private fun isShutterKey(keyCode: Int): Boolean = when (keyCode) {
        android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> cameraVm.volumeKeysAreShutter()
        android.view.KeyEvent.KEYCODE_CAMERA -> cameraVm.cameraOnScreen
        else -> false
    }

    private fun takeLink(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_VIEW) intent.dataString?.let { recipeLink.value = it }
    }
}

/** Decides the first screen from persisted settings (introduction until completed once). */
@HiltViewModel
class StartViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val onboardingDone: StateFlow<Boolean?> = settings.settings.map { it.onboardingDone }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

@Composable
private fun App(recipeLink: String?, onLinkHandled: () -> Unit) {
    val start: StartViewModel = hiltViewModel()
    val done by start.onboardingDone.collectAsStateWithLifecycle()
    // Settings load in a few ms; until then show the camera's ink so nothing flashes.
    val decided = done ?: run { Box(Modifier.fillMaxSize().background(FcColors.Ink)); return }

    val nav = rememberNavController()
    // One camera ViewModel shared by camera and settings so settings changes apply immediately.
    val cameraVm: CameraViewModel = hiltViewModel()
    val fade = tween<Float>(380)

    NavHost(
        nav, startDestination = remember { if (decided) "camera" else "onboarding" },
        enterTransition = { fadeIn(fade) }, exitTransition = { fadeOut(fade) },
        popEnterTransition = { fadeIn(fade) }, popExitTransition = { fadeOut(fade) },
    ) {
        composable("onboarding") {
            OnboardingScreen(hiltViewModel(), onFinished = {
                nav.navigate("camera") { popUpTo("onboarding") { inclusive = true }; launchSingleTop = true }
            })
        }
        composable("camera") {
            CameraPermissionGate(onGranted = { cameraVm.onPermission(it) }) {
                CameraScreen(
                    cameraVm, onOpenSettings = { nav.navigate("settings") }, onOpenLibrary = { nav.navigate("library") },
                    onOpenGuide = { nav.navigate("recipeguide") },
                    onOpenGallery = { uri -> if (uri != null) nav.navigate("photo/${Uri.encode(uri.toString())}") else nav.navigate("gallery") },
                )
            }
        }
        composable("gallery") {
            GalleryScreen(hiltViewModel(), onBack = { nav.popBackStack() }, onOpen = { uri -> nav.navigate("photo/${Uri.encode(uri.toString())}") })
        }
        composable("photo/{uri}") {
            PhotoScreen(hiltViewModel(), onBack = { nav.popBackStack() }, onAll = {
                nav.navigate("gallery") { popUpTo("camera") }
            })
        }
        composable("library") {
            RecipeLibraryScreen(
                cameraVm, onBack = { nav.popBackStack() }, onEdit = { id -> cameraVm.startEditing(id); nav.popBackStack() },
                onGuide = { nav.navigate("recipeguide") },
            )
        }
        composable("recipeguide") {
            com.filmcraft.app.guide.RecipeGuideScreen(
                hiltViewModel(),
                onClose = { nav.popBackStack() },
                // A new recipe opens in the editor over the live viewfinder.
                onCreate = { cameraVm.newRecipe(); nav.popBackStack("camera", inclusive = false) },
                onBrowse = { nav.navigate("library") { popUpTo("camera") } },
            )
        }
        composable("settings") {
            SettingsScreen(
                cameraVm, onBack = { nav.popBackStack() }, onAudit = { nav.navigate("audit") }, onValidation = { nav.navigate("validation") },
                onRecipeGuide = { nav.navigate("recipeguide") },
                onShowIntroduction = {
                    cameraVm.updateSettings { it.copy(onboardingDone = false, introSeen = false) }
                    nav.navigate("onboarding") { popUpTo("camera") { inclusive = true } }
                },
            )
        }
        composable("validation") { ValidationScreen(hiltViewModel(), onBack = { nav.popBackStack() }) }
        composable("audit") { AuditScreen(hiltViewModel(), onBack = { nav.popBackStack() }) }
    }
    if (recipeLink != null) RecipeLinkDialog(recipeLink, cameraVm, onDone = onLinkHandled)
}

/** Confirms adding a recipe opened from a QR-code link, then imports it. */
@Composable
private fun RecipeLinkDialog(link: String, vm: CameraViewModel, onDone: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val json = remember(link) { com.filmcraft.recipe.RecipeQr.decode(link) }
    val name = remember(json) {
        json?.let { (com.filmcraft.recipe.RecipeCodec.decode(it) as? com.filmcraft.recipe.DecodeResult.Success)?.recipes?.singleOrNull()?.name }
    }
    if (json == null || name == null) {
        androidx.compose.runtime.LaunchedEffect(link) {
            android.widget.Toast.makeText(context, "That link is not a valid NOIRA recipe.", android.widget.Toast.LENGTH_LONG).show()
            onDone()
        }
        return
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Add “$name”?") },
        text = { Text("A shared recipe. It is added to your recipes; nothing else changes.") },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                scope.launch {
                    val msg = com.filmcraft.app.recipes.importMessage(vm, json)
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }
                onDone()
            }) { Text("Add") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/** Asks for the camera when the camera is first shown (not before the introduction). */
@Composable
private fun CameraPermissionGate(onGranted: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(granted) { onGranted(granted) }
    if (granted) { content(); return }
    Column(
        Modifier.fillMaxSize().background(FcColors.Ink).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("NOIRA needs the camera", style = FcType.Title)
        Text("Photos are processed on this device and saved to Pictures/Noira.", style = FcType.Caption, modifier = Modifier.padding(top = 8.dp))
        if (asked) Text("ALLOW CAMERA", style = FcType.Label.copy(color = FcColors.Amber),
            modifier = Modifier.padding(top = 24.dp).clickable { launcher.launch(Manifest.permission.CAMERA) })
    }
}
