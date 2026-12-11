package com.filmcraft.app.recipes

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeQr
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Shows [recipe] as a QR code another Noira can scan; can also share it as an image. */
@Composable
fun RecipeQrDialog(recipe: Recipe, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val payload = remember(recipe) { RecipeQr.encode(recipe) }
    val fits = RecipeQr.fits(payload)
    val qr = remember(payload) { if (fits) QrCodes.render(payload, 720) else null }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 440.dp).fillMaxWidth()
                .clip(RoundedCornerShape(26.dp)).background(FcColors.Ink).border(1.dp, FcColors.Line, RoundedCornerShape(26.dp))
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SHARE RECIPE", style = FcType.Mono.copy(color = FcColors.Muted))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(5.dp).background(FcColors.Amber, CircleShape))
            }
            Spacer(Modifier.height(10.dp))
            Text(recipe.name, style = FcType.Title)
            Spacer(Modifier.height(16.dp))
            if (qr != null) {
                Image(
                    remember(qr) { qr.asImageBitmap() }, "QR code for ${recipe.name}",
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Color.White),
                    filterQuality = FilterQuality.None,
                )
                Spacer(Modifier.height(12.dp))
                Text("Scan in Noira: Recipes › Import › Scan QR code. The phone's camera app may also open it in Noira.", style = FcType.Caption)
            } else {
                Text("This recipe is too large for a QR code. Share it as a file instead.", style = FcType.Body)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (qr != null) Pill("Share image", filled = false, modifier = Modifier.weight(1f)) { shareImage(context, QrCodes.card(payload, recipe.name), recipe.name) }
                Pill("Done", filled = true, modifier = Modifier.weight(1f), onClick = onDismiss)
            }
        }
    }
}

/** Ways to import a recipe by QR code: live scan, or a picture of a code. */
class QrImport(val scan: () -> Unit, val fromPhoto: () -> Unit)

/**
 * Wires up QR import. [onRecipeText] receives the recipe-file JSON of a Noira code; [onMessage]
 * reports codes that are not recipes and scanner errors.
 */
@Composable
fun rememberQrImport(onRecipeText: (String) -> Unit, onMessage: (String) -> Unit): QrImport {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun handle(text: String?) {
        if (text == null) { onMessage("No QR code found in that picture."); return }
        RecipeQr.decode(text)?.let(onRecipeText) ?: onMessage("That QR code is not a Noira recipe.")
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch { handle(withContext(Dispatchers.Default) { QrCodes.read(context, uri) }) }
    }
    return remember {
        QrImport(
            scan = {
                val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                GmsBarcodeScanning.getClient(context, options).startScan()
                    .addOnSuccessListener { handle(it.rawValue ?: "") }
                    .addOnFailureListener { onMessage("The scanner is unavailable (${it.message ?: "Google Play services"}). Try a picture of the code instead.") }
            },
            fromPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        )
    }
}

@Composable
private fun Pill(text: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(50))
            .background(if (filled) FcColors.Paper else Color.Transparent)
            .border(1.dp, if (filled) FcColors.Paper else FcColors.Line, RoundedCornerShape(50))
            .clickable(onClick = onClick).semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = FcType.Body.copy(color = if (filled) FcColors.Ink else FcColors.Paper)) }
}

private fun shareImage(context: Context, bmp: Bitmap, name: String) {
    val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "recipe" }
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val f = File(dir, "$safe QR.png")
    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(i, "Share recipe QR code"))
}
