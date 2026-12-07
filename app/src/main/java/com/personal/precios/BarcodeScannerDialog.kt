package com.personal.precios

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.R
import com.example.databinding.DialogBarcodeScannerBinding
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class BarcodeScannerDialog(
    private val contextOwner: LifecycleOwner,
    private val onBarcodeScanned: (String) -> Unit,
    private val onError: () -> Unit
) {
    private var dialog: Dialog? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraExecutor: ExecutorService? = null
    private val barcodeHandled = AtomicBoolean(false)

    fun show() {
        val activity = contextOwner as? android.app.Activity ?: return
        val binding = DialogBarcodeScannerBinding.inflate(LayoutInflater.from(activity))

        val dlg = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            setContentView(binding.root)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setOnDismissListener { cleanup() }
        }

        binding.btnCloseScanner.setOnClickListener {
            dlg.dismiss()
        }

        dialog = dlg
        dlg.show()
        startCamera(activity, binding)
    }

    private fun startCamera(
        activity: android.app.Activity,
        binding: DialogBarcodeScannerBinding
    ) {
        val executor = Executors.newSingleThreadExecutor().also { cameraExecutor = it }
        val scanner = BarcodeScanning.getClient()
        val providerFuture = ProcessCameraProvider.getInstance(activity)

        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = binding.previewView.surfaceProvider
                }

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { imageAnalysis ->
                        imageAnalysis.setAnalyzer(executor) { imageProxy ->
                            processImageProxy(scanner, imageProxy)
                        }
                    }

                provider.unbindAll()
                provider.bindToLifecycle(
                    contextOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            } catch (_: Exception) {
                dialog?.dismiss()
                onError()
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun processImageProxy(
        scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
        imageProxy: ImageProxy
    ) {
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

                if (!rawValue.isNullOrEmpty() && barcodeHandled.compareAndSet(false, true)) {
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

    private fun cleanup() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        cameraExecutor?.shutdown()
        cameraExecutor = null
    }
}
