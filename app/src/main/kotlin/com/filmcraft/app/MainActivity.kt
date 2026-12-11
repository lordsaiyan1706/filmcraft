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
import com.filmcraft.app.camera.CameraViewModel
import com.filmcraft.app.settings.SettingsScreen
import com.filmcraft.app.gallery.GalleryScreen
import com.filmcraft.app.gallery.PhotoScreen
import android.net.Uri
import com.filmcraft.app.recipes.RecipeLibraryScreen
import com.filmcraft.app.validation.ValidationScreen
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.design.FilmCraftTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FilmCraftTheme { App() } }
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    val nav = rememberNavController()
    // One camera ViewModel shared by camera and settings so settings changes apply immediately.
    val cameraVm: CameraViewModel = hiltViewModel()
    LaunchedEffect(granted) { cameraVm.onPermission(granted) }

    if (!granted) {
        Column(
            Modifier.fillMaxSize().background(FcColors.Ink).padding(32.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("FilmCraft needs the camera", style = FcType.Title)
            Text("Photos are processed on this device and saved to Pictures/FilmCraft.", style = FcType.Caption, modifier = Modifier.padding(top = 8.dp))
            if (asked) Text("ALLOW CAMERA", style = FcType.Label.copy(color = FcColors.Amber),
                modifier = Modifier.padding(top = 24.dp).clickable { launcher.launch(Manifest.permission.CAMERA) })
        }
        return
    }
    NavHost(nav, startDestination = "camera") {
        composable("camera") {
            CameraScreen(
                cameraVm, onOpenSettings = { nav.navigate("settings") }, onOpenLibrary = { nav.navigate("library") },
                onOpenGallery = { uri -> if (uri != null) nav.navigate("photo/${Uri.encode(uri.toString())}") else nav.navigate("gallery") },
            )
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
            RecipeLibraryScreen(cameraVm, onBack = { nav.popBackStack() }, onEdit = { id -> cameraVm.startEditing(id); nav.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(cameraVm, onBack = { nav.popBackStack() }, onAudit = { nav.navigate("audit") }, onValidation = { nav.navigate("validation") })
        }
        composable("validation") { ValidationScreen(hiltViewModel(), onBack = { nav.popBackStack() }) }
        composable("audit") { AuditScreen(hiltViewModel(), onBack = { nav.popBackStack() }) }
    }
}
