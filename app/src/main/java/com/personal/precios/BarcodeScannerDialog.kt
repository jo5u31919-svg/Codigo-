package com.personal.precios

import android.app.Activity
import android.app.Dialog
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.R
import com.example.databinding.DialogBarcodeScannerBinding
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class ScanMode {
    BARCODE,
    OCR
}

class BarcodeScannerDialog(
    private val contextOwner: LifecycleOwner,
    private val initialMode: ScanMode = ScanMode.BARCODE,
    private val onBarcodeScanned: (String) -> Unit,
    private val onOcrScanned: (OcrConsultorResult) -> Unit,
    private val onError: () -> Unit
) {
    private var dialog: Dialog? = null
    private var binding: DialogBarcodeScannerBinding? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraExecutor: ExecutorService? = null
    private var imageCapture: ImageCapture? = null
    private var barcodeScanner: BarcodeScanner? = null
    private var textRecognizer: TextRecognizer? = null

    private var currentMode: ScanMode = initialMode
    private val resultHandled = AtomicBoolean(false)

    fun show() {
        val activity = contextOwner as? Activity ?: return
        val dlgBinding = DialogBarcodeScannerBinding.inflate(LayoutInflater.from(activity))
        binding = dlgBinding

        val dlg = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            setContentView(dlgBinding.root)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setOnDismissListener { cleanup() }
        }

        dlgBinding.btnCloseScanner.setOnClickListener {
            dlg.dismiss()
        }

        dlgBinding.btnCaptureOcr.setOnClickListener {
            captureAndRecognizeText(activity, dlgBinding)
        }

        currentMode = initialMode
        applyModeUi(dlgBinding)

        dlgBinding.toggleScanMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val targetMode = if (checkedId == R.id.btnModeOcr) ScanMode.OCR else ScanMode.BARCODE
            if (targetMode != currentMode) {
                currentMode = targetMode
                applyModeUi(dlgBinding)
                bindCameraUseCases(activity, dlgBinding)
            }
        }

        dialog = dlg
        dlg.show()
        startCamera(activity, dlgBinding)
    }

    private fun applyModeUi(dlgBinding: DialogBarcodeScannerBinding) {
        val isOcr = currentMode == ScanMode.OCR
        val expectedCheckedId = if (isOcr) R.id.btnModeOcr else R.id.btnModeBarcode
        if (dlgBinding.toggleScanMode.checkedButtonId != expectedCheckedId) {
            dlgBinding.toggleScanMode.check(expectedCheckedId)
        }

        dlgBinding.tvScannerTitle.setText(
            if (isOcr) R.string.scanner_ocr_title else R.string.scanner_title
        )
        dlgBinding.tvScannerHint.setText(
            if (isOcr) R.string.scanner_ocr_hint else R.string.scanner_hint
        )
        dlgBinding.btnCaptureOcr.visibility = if (isOcr) View.VISIBLE else View.GONE

        val density = dlgBinding.root.resources.displayMetrics.density
        val params = dlgBinding.scannerReticle.layoutParams
        if (isOcr) {
            params.width = (310 * density).toInt()
            params.height = (230 * density).toInt()
        } else {
            params.width = (280 * density).toInt()
            params.height = (160 * density).toInt()
        }
        dlgBinding.scannerReticle.layoutParams = params
    }

    private fun startCamera(
        activity: Activity,
        dlgBinding: DialogBarcodeScannerBinding
    ) {
        if (cameraExecutor == null) {
            cameraExecutor = Executors.newSingleThreadExecutor()
        }
        if (barcodeScanner == null) {
            barcodeScanner = BarcodeScanning.getClient()
        }
        if (textRecognizer == null) {
            textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }

        val providerFuture = ProcessCameraProvider.getInstance(activity)
        providerFuture.addListener({
            try {
                cameraProvider = providerFuture.get()
                bindCameraUseCases(activity, dlgBinding)
            } catch (_: Exception) {
                dialog?.dismiss()
                onError()
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    private fun bindCameraUseCases(
        activity: Activity,
        dlgBinding: DialogBarcodeScannerBinding
    ) {
        val provider = cameraProvider ?: return
        val executor = cameraExecutor ?: return

        try {
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = dlgBinding.previewView.surfaceProvider
            }

            provider.unbindAll()

            if (currentMode == ScanMode.BARCODE) {
                imageCapture = null
                val scanner = barcodeScanner ?: BarcodeScanning.getClient().also { barcodeScanner = it }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { imageAnalysis ->
                        imageAnalysis.setAnalyzer(executor) { imageProxy ->
                            processBarcodeFrame(scanner, imageProxy)
                        }
                    }

                provider.bindToLifecycle(
                    contextOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            } else {
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = capture

                provider.bindToLifecycle(
                    contextOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture
                )
            }
        } catch (_: Exception) {
            dialog?.dismiss()
            onError()
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun processBarcodeFrame(
        scanner: BarcodeScanner,
        imageProxy: ImageProxy
    ) {
        if (currentMode != ScanMode.BARCODE || resultHandled.get()) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener { barcodes ->
                val rawValue = barcodes
                    .firstOrNull { it.format != Barcode.FORMAT_UNKNOWN && !it.rawValue.isNullOrBlank() }
                    ?.rawValue
                    ?.trim()

                if (!rawValue.isNullOrEmpty() && resultHandled.compareAndSet(false, true)) {
                    dialog?.window?.decorView?.post {
                        dialog?.dismiss()
                        onBarcodeScanned(rawValue)
                    }
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun captureAndRecognizeText(
        activity: Activity,
        dlgBinding: DialogBarcodeScannerBinding
    ) {
        val capture = imageCapture ?: return
        val executor = cameraExecutor ?: return
        val recognizer = textRecognizer ?: return

        dlgBinding.btnCaptureOcr.isEnabled = false
        dlgBinding.btnCaptureOcr.setText(R.string.scanner_capturing_ocr)

        capture.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                @OptIn(ExperimentalGetImage::class)
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    val mediaImage = imageProxy.image
                    if (mediaImage == null) {
                        imageProxy.close()
                        resetOcrCaptureButton(activity, dlgBinding, showRetryHint = true)
                        return
                    }

                    val inputImage = InputImage.fromMediaImage(
                        mediaImage,
                        imageProxy.imageInfo.rotationDegrees
                    )
                    recognizer.process(inputImage)
                        .addOnSuccessListener { visionText ->
                            val parsed = ConsultorOcrParser.parseVisionText(visionText)
                            if (parsed.hasAnyData && resultHandled.compareAndSet(false, true)) {
                                dlgBinding.root.post {
                                    dialog?.dismiss()
                                    onOcrScanned(parsed)
                                }
                            } else {
                                resetOcrCaptureButton(activity, dlgBinding, showRetryHint = true)
                            }
                        }
                        .addOnFailureListener {
                            resetOcrCaptureButton(activity, dlgBinding, showRetryHint = true)
                        }
                        .addOnCompleteListener {
                            imageProxy.close()
                        }
                }

                override fun onError(exception: ImageCaptureException) {
                    resetOcrCaptureButton(activity, dlgBinding, showRetryHint = true)
                }
            }
        )
    }

    private fun resetOcrCaptureButton(
        activity: Activity,
        dlgBinding: DialogBarcodeScannerBinding,
        showRetryHint: Boolean
    ) {
        activity.runOnUiThread {
            if (dialog?.isShowing != true) return@runOnUiThread
            dlgBinding.btnCaptureOcr.isEnabled = true
            dlgBinding.btnCaptureOcr.setText(R.string.scanner_capture_ocr)
            if (showRetryHint) {
                dlgBinding.tvScannerHint.setText(R.string.scanner_ocr_no_data)
            }
        }
    }

    private fun cleanup() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        try {
            barcodeScanner?.close()
        } catch (_: Exception) {
        }
        try {
            textRecognizer?.close()
        } catch (_: Exception) {
        }
        barcodeScanner = null
        textRecognizer = null
        imageCapture = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        binding = null
    }
}
