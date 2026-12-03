package com.example.idphoto

import android.graphics.Bitmap
import androidx.annotation.OptIn as AndroidOptIn
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors
import kotlin.math.abs

data class FaceStatus(val ok: Boolean, val hint: String)

/**
 * The guide is drawn so that a correctly placed face has:
 *  - height ~46 % of the preview height (valid range 40-52 %)
 *  - centre at x = 50 %, y ~54 % from the top
 * Tweak the numbers below if the check is too strict or too loose.
 */
object FaceCheck {
    fun evaluate(faces: List<Face>, w: Int, h: Int): FaceStatus {
        if (faces.isEmpty()) return FaceStatus(false, "No face found")
        if (faces.size > 1) return FaceStatus(false, "Only one person in the picture, please")
        val f = faces[0]
        if (abs(f.headEulerAngleY) > 12f) return FaceStatus(false, "Look straight at the camera")
        if (abs(f.headEulerAngleZ) > 10f) return FaceStatus(false, "Keep your head level")
        val b = f.boundingBox
        val height = b.height().toFloat() / h
        val cx = b.exactCenterX() / w
        val cy = b.exactCenterY() / h
        if (height < 0.40f) return FaceStatus(false, "Move closer")
        if (height > 0.52f) return FaceStatus(false, "Move back")
        if (abs(cx - 0.5f) > 0.06f || abs(cy - 0.54f) > 0.07f)
            return FaceStatus(false, "Centre your face in the oval")
        return FaceStatus(true, "Perfect - hold still and tap the button")
    }
}

@Composable
fun CameraScreen(
    onPhoto: (Bitmap, Int) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var useFront by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf(FaceStatus(false, "Looking for your face...")) }

    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }
    val detector = remember {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .build()
        )
    }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
            detector.close()
        }
    }

    DisposableEffect(useFront) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            val p = future.get()
            provider = p
            val preview = Preview.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { proxy ->
                analyze(proxy, detector) { status = it }
            }
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA
            else CameraSelector.DEFAULT_BACK_CAMERA
            p.unbindAll()
            p.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture, analysis)
        }, ContextCompat.getMainExecutor(context))
        onDispose { provider?.unbindAll() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            GuideOverlay(ok = status.ok)
        }

        Text(
            text = status.hint,
            color = if (status.ok) Color.Green else Color.White,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(16.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onCancel) { Text("Cancel", color = Color.White) }

            Button(
                onClick = {
                    imageCapture.takePicture(
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val bmp = image.toBitmap()
                                val rotation = image.imageInfo.rotationDegrees
                                image.close()
                                onPhoto(bmp, rotation)
                            }

                            override fun onError(exception: ImageCaptureException) {
                                status = FaceStatus(false, "Capture failed, try again")
                            }
                        }
                    )
                },
                enabled = status.ok,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Green,
                    disabledContainerColor = Color.Gray
                ),
                modifier = Modifier.size(76.dp)
            ) {}

            TextButton(onClick = { useFront = !useFront }) {
                Text("Flip", color = Color.White)
            }
        }
    }
}

@AndroidOptIn(ExperimentalGetImage::class)
private fun analyze(
    proxy: ImageProxy,
    detector: FaceDetector,
    onResult: (FaceStatus) -> Unit
) {
    val media = proxy.image
    if (media == null) {
        proxy.close()
        return
    }
    val rotation = proxy.imageInfo.rotationDegrees
    val upright = rotation % 180 == 0
    val w = if (upright) proxy.width else proxy.height
    val h = if (upright) proxy.height else proxy.width
    detector.process(InputImage.fromMediaImage(media, rotation))
        .addOnSuccessListener { faces -> onResult(FaceCheck.evaluate(faces, w, h)) }
        .addOnCompleteListener { proxy.close() }
}

@Composable
private fun GuideOverlay(ok: Boolean) {
    val colour = if (ok) Color.Green else Color.White
    Canvas(modifier = Modifier.fillMaxSize()) {
        // 35:45 frame, 80 % of the width
        val fw = size.width * 0.8f
        val fh = fw * 45f / 35f
        val fx = (size.width - fw) / 2f
        val fy = (size.height - fh) / 2f
        drawRect(
            color = colour.copy(alpha = 0.8f),
            topLeft = Offset(fx, fy),
            size = Size(fw, fh),
            style = Stroke(width = 3f)
        )
        // head oval: 75 % of the photo height, 10 % space above
        val ow = fh * 0.525f
        val oh = fh * 0.75f
        drawOval(
            color = colour,
            topLeft = Offset(fx + fw / 2f - ow / 2f, fy + fh * 0.10f),
            size = Size(ow, oh),
            style = Stroke(width = 5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(24f, 16f)))
        )
    }
}
