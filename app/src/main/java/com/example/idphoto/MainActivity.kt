package com.example.idphoto

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) { App() }
            }
        }
    }
}

private enum class Screen { HOME, CAMERA, RESULT }

@Composable
fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var screen by remember { mutableStateOf(Screen.HOME) }
    var processing by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var sheet by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) screen = Screen.CAMERA else message = "Camera permission is required."
    }

    fun openCamera() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) screen = Screen.CAMERA else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (screen) {
            Screen.HOME -> HomeScreen(onOpenCamera = { openCamera() })

            Screen.CAMERA -> CameraScreen(
                onPhoto = { bitmap, rotation ->
                    screen = Screen.HOME
                    processing = true
                    scope.launch {
                        try {
                            val p = PhotoProcessor.makePassportPhoto(bitmap, rotation)
                            val s = PhotoProcessor.makePrintSheet(p)
                            photo = p
                            sheet = s
                            screen = Screen.RESULT
                        } catch (e: Exception) {
                            message = e.message ?: "Processing failed."
                        } finally {
                            processing = false
                        }
                    }
                },
                onCancel = { screen = Screen.HOME }
            )

            Screen.RESULT -> {
                val p = photo
                val s = sheet
                if (p != null && s != null) {
                    ResultScreen(
                        photo = p,
                        sheet = s,
                        onRetake = {
                            photo = null
                            sheet = null
                            openCamera()
                        }
                    )
                }
            }
        }

        if (processing) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Surface(color = Color(0xCC000000), modifier = Modifier.fillMaxSize()) {}
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Text("Processing photo...", color = Color.White)
                }
            }
        }

        if (message != null) {
            AlertDialog(
                onDismissRequest = { message = null },
                confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
                title = { Text("Error") },
                text = { Text(message ?: "") }
            )
        }
    }
}

@Composable
private fun HomeScreen(onOpenCamera: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("ID Photo 35x45", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        Text(
            "- Plain light, face the light\n" +
                "- Neutral expression, mouth closed\n" +
                "- Remove glasses and hats\n" +
                "- Fit your head inside the oval",
            textAlign = TextAlign.Start
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onOpenCamera, modifier = Modifier.fillMaxWidth()) {
            Text("Open camera")
        }
    }
}

@Composable
private fun ResultScreen(photo: Bitmap, sheet: Bitmap, onRetake: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Your photo (35 x 45 mm)", fontWeight = FontWeight.Bold)
        Image(
            bitmap = photo.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.height(260.dp)
        )

        Text("Print sheet (15 x 20 cm)", fontWeight = FontWeight.Bold)
        Image(
            bitmap = sheet.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.height(300.dp)
        )

        Button(
            onClick = {
                val ok = saveToGallery(context, sheet, "idphoto_sheet") != null
                Toast.makeText(
                    context,
                    if (ok) "Saved to Pictures/IDPhoto" else "Save failed",
                    Toast.LENGTH_SHORT
                ).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save print sheet to gallery") }

        OutlinedButton(
            onClick = {
                val uri = saveToGallery(context, sheet, "idphoto_sheet")
                if (uri != null) shareImage(context, uri)
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Share / print sheet") }

        OutlinedButton(
            onClick = {
                val ok = saveToGallery(context, photo, "idphoto_single") != null
                Toast.makeText(
                    context,
                    if (ok) "Saved to Pictures/IDPhoto" else "Save failed",
                    Toast.LENGTH_SHORT
                ).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save single photo") }

        TextButton(onClick = onRetake) { Text("Retake photo") }
    }
}

private fun saveToGallery(context: Context, bitmap: Bitmap, name: String): Uri? {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "${name}_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/IDPhoto")
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    val written = resolver.openOutputStream(uri)?.use {
        bitmap.compress(Bitmap.CompressFormat.JPEG, 97, it)
    } ?: false
    return if (written) uri else null
}

private fun shareImage(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share / print"))
}
