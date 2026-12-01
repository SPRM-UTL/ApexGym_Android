package com.sprm.apexgym.feature.tienda

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.sprm.apexgym.R
import com.sprm.apexgym.core.network.api.ValidarEntregaQrRequest
import com.sprm.apexgym.core.network.client.RetrofitClient
import com.sprm.apexgym.core.network.dataExitosa
import com.sprm.apexgym.core.network.mensajeDeError
import com.sprm.apexgym.core.ui.navigateToSubscreen
import com.sprm.apexgym.core.ui.popSeguro
import com.sprm.apexgym.databinding.FragmentEntregaQrScannerBinding
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class EntregaQrScannerFragment : Fragment() {

    private var _binding: FragmentEntregaQrScannerBinding? = null
    private val binding get() = _binding!!

    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var linternaActiva = false
    @Volatile
    private var procesandoQr = false

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var barcodeScanner: BarcodeScanner

    private val solicitarPermisoCamara = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { concedido ->
        if (concedido) {
            iniciarCamara()
        } else {
            binding.tvScannerInstruction.text = "Permiso de cámara requerido. Usa folio manual."
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentEntregaQrScannerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        cameraExecutor = Executors.newSingleThreadExecutor()
        val opciones = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        barcodeScanner = BarcodeScanning.getClient(opciones)

        binding.flBack.setOnClickListener { popSeguro() }
        binding.btnFolioManual.setOnClickListener { mostrarDialogoFolioManual() }

        binding.flFlashlight.setOnClickListener {
            val cam = camera ?: return@setOnClickListener
            if (!cam.cameraInfo.hasFlashUnit()) {
                Toast.makeText(requireContext(), "Este dispositivo no tiene flash", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            linternaActiva = !linternaActiva
            cam.cameraControl.enableTorch(linternaActiva)
            binding.ivFlashlight.setImageResource(
                if (linternaActiva) R.drawable.ic_flashlight_on else R.drawable.ic_flashlight_off
            )
            binding.ivFlashlight.setColorFilter(
                ContextCompat.getColor(
                    requireContext(),
                    if (linternaActiva) R.color.apex_orange else R.color.apex_text_primary
                )
            )
        }

        val concedido = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (concedido) {
            iniciarCamara()
        } else {
            solicitarPermisoCamara.launch(Manifest.permission.CAMERA)
        }
    }

    private fun iniciarCamara() {
        val providerFuture = ProcessCameraProvider.getInstance(requireContext())
        providerFuture.addListener({
            if (!isAdded || _binding == null || isHidden) return@addListener
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = binding.previewView.surfaceProvider
                }
                val analisis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                            analizarFrame(imageProxy)
                        }
                    }

                provider.unbindAll()
                camera = provider.bindToLifecycle(
                    viewLifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analisis
                )
            } catch (_: Exception) {
                if (isAdded && _binding != null) {
                    binding.tvScannerInstruction.text = "No se pudo iniciar la cámara. Usa folio manual."
                }
            }
        }, ContextCompat.getMainExecutor(requireContext()))
    }

    private fun detenerCamara() {
        if (linternaActiva) {
            try {
                camera?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
            linternaActiva = false
            if (_binding != null && isAdded) {
                binding.ivFlashlight.setImageResource(R.drawable.ic_flashlight_off)
                binding.ivFlashlight.setColorFilter(
                    ContextCompat.getColor(requireContext(), R.color.apex_text_primary)
                )
            }
        }
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        camera = null
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!isAdded || _binding == null) return
        if (hidden) {
            procesandoQr = true
            detenerCamara()
        } else {
            reanudarEscaneo()
            val concedido = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (concedido) {
                iniciarCamara()
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analizarFrame(imageProxy: ImageProxy) {
        if (procesandoQr) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        barcodeScanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                val rawQr = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                if (!rawQr.isNullOrBlank() && !procesandoQr) {
                    procesandoQr = true
                    requireActivity().runOnUiThread {
                        if (isAdded) validarCodigoTicket(rawQr)
                    }
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun mostrarDialogoFolioManual() {
        procesandoQr = true
        val input = EditText(requireContext()).apply {
            hint = "Ej. 33"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val padding = (18 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(requireContext()).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Validar compra por folio")
            .setView(container)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> reanudarEscaneo() }
            .setPositiveButton("Validar") { _, _ ->
                val texto = input.text?.toString()?.trim().orEmpty()
                if (texto.isBlank()) {
                    Toast.makeText(requireContext(), "Ingresa un folio válido", Toast.LENGTH_SHORT).show()
                    reanudarEscaneo()
                } else {
                    validarCodigoTicket(texto)
                }
            }
            .show()
    }

    private fun validarCodigoTicket(rawCodigo: String) {
        val codigo = rawCodigo.trim()
        if (codigo.startsWith("APEXGYM|", ignoreCase = true) || codigo.matches(Regex("^APX-[A-F0-9]{8,32}$", RegexOption.IGNORE_CASE))) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("QR de acceso de socio")
                .setMessage("Este código es un pase de membresía/acceso al gimnasio. Para registrar asistencia usa Recepción → Escanear QR.")
                .setCancelable(false)
                .setPositiveButton("Aceptar") { _, _ -> reanudarEscaneo() }
                .show()
            return
        }

        binding.tvScannerInstruction.text = "Validando ticket de compra…"
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val resp = RetrofitClient.empleadoService.validarEntregaQr(ValidarEntregaQrRequest(codigo))
                val data = resp.dataExitosa()
                if (!isAdded) return@launch
                if (data == null || data.venta == null) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Ticket no válido")
                        .setMessage(resp.mensajeDeError() ?: "No se pudo validar el código del ticket.")
                        .setCancelable(false)
                        .setPositiveButton("Aceptar") { _, _ -> reanudarEscaneo() }
                        .show()
                    return@launch
                }
                detenerCamara()
                navigateToSubscreen(
                    target = EntregaQrDetalleFragment.newInstance(data),
                    hideCurrent = true
                )
            } catch (_: Exception) {
                if (isAdded) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Error de conexión")
                        .setMessage("No se pudo validar el ticket con el servidor.")
                        .setCancelable(false)
                        .setPositiveButton("Reintentar") { _, _ -> reanudarEscaneo() }
                        .show()
                }
            }
        }
    }

    private fun reanudarEscaneo() {
        binding.tvScannerInstruction.text = "Apunta al código QR del ticket de compra"
        procesandoQr = false
    }

    override fun onDestroyView() {
        super.onDestroyView()
        detenerCamara()
        if (::barcodeScanner.isInitialized) barcodeScanner.close()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        _binding = null
    }
}
