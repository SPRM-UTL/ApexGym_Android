package com.sprm.apexgym.feature.tienda

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.gson.Gson
import com.sprm.apexgym.R
import com.sprm.apexgym.core.network.api.ConfirmarEntregaRequest
import com.sprm.apexgym.core.network.api.DetalleVentaItemDto
import com.sprm.apexgym.core.network.api.ValidarEntregaQrResponseDto
import com.sprm.apexgym.core.network.client.RetrofitClient
import com.sprm.apexgym.core.network.dataExitosa
import com.sprm.apexgym.core.network.formatearFecha
import com.sprm.apexgym.core.network.formatearMoneda
import com.sprm.apexgym.core.network.formatearMonedaSinSufijo
import com.sprm.apexgym.core.network.mensajeDeError
import com.sprm.apexgym.core.network.mensajeUsuario
import com.sprm.apexgym.core.ui.InputFilters
import com.sprm.apexgym.core.ui.popSeguro
import com.sprm.apexgym.databinding.FragmentEntregaQrDetalleBinding
import kotlinx.coroutines.launch

class EntregaQrDetalleFragment : Fragment() {

    private var _binding: FragmentEntregaQrDetalleBinding? = null
    private val binding get() = _binding!!

    private var datosEntrega: ValidarEntregaQrResponseDto? = null
    private var metodoSeleccionado: String = METODO_EFECTIVO
    private var procesando: Boolean = false
    private var entregaCompletada: Boolean = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentEntregaQrDetalleBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val json = arguments?.getString(ARG_DATOS_JSON)
        datosEntrega = try {
            if (!json.isNullOrBlank()) Gson().fromJson(json, ValidarEntregaQrResponseDto::class.java) else null
        } catch (_: Exception) {
            null
        }

        val data = datosEntrega
        if (data?.venta == null) {
            popSeguro()
            return
        }

        binding.flBack.setOnClickListener {
            ocultarTeclado()
            popSeguro()
        }
        binding.btnSecundario.setOnClickListener {
            ocultarTeclado()
            popSeguro()
        }

        binding.etEfectivoRecibido.filters = InputFilters.decimalAmount(maxIntegers = 7, maxDecimals = 2)
        binding.etReferenciaPago.filters = InputFilters.voucherFolio(60)
        binding.etEfectivoRecibido.doAfterTextChanged {
            binding.tvErrorEntrega.visibility = View.GONE
            actualizarEstadoCambio()
        }

        binding.cardMetodoEfectivo.setOnClickListener { seleccionarMetodo(METODO_EFECTIVO) }
        binding.cardMetodoTarjeta.setOnClickListener { seleccionarMetodo(METODO_TARJETA) }
        binding.cardMetodoTransferencia.setOnClickListener { seleccionarMetodo(METODO_TRANSFERENCIA) }

        binding.btnAccionPrincipal.setOnClickListener {
            if (entregaCompletada || !data.puedeEntregar) {
                ocultarTeclado()
                popSeguro()
            } else {
                ejecutarConfirmacion()
            }
        }

        renderizarTicket(data)
    }

    private fun renderizarTicket(data: ValidarEntregaQrResponseDto) {
        val venta = data.venta ?: return
        val folio = venta.folioVenta?.id ?: venta.id
        val cliente = venta.cliente?.nombreCompleto?.ifBlank { "Cliente de mostrador" } ?: "Cliente de mostrador"
        val items = venta.detalleVenta.orEmpty()

        binding.tvTopBarTitle.text = if (data.requiereCobro) "Cobro y Entrega" else "Entrega de Ticket"
        binding.tvFolioTitulo.text = "Ticket #$folio"
        binding.tvClienteNombre.text = cliente

        val metaPartes = buildList {
            if (!venta.createdAt.isNullOrBlank()) {
                add("Fecha: ${formatearFecha(venta.createdAt)}")
            }
            if (data.requiereCobro && !data.reservaExpiraEn.isNullOrBlank()) {
                add("Reserva vigente hoy hasta ${formatearFecha(data.reservaExpiraEn, "HH:mm")}")
            }
        }
        if (metaPartes.isNotEmpty()) {
            binding.tvMetaTicket.text = metaPartes.joinToString(" • ")
            binding.tvMetaTicket.visibility = View.VISIBLE
        } else {
            binding.tvMetaTicket.visibility = View.GONE
        }

        when {
            data.yaEntregada -> aplicarBadge("Entregado", "#E8F5E9", "#2E7D32")
            data.requiereCobro -> aplicarBadge("Por cobrar y entregar", "#E3F2FD", "#1565C0")
            data.puedeEntregar -> aplicarBadge("Pagado · Por entregar", "#FFF3E0", "#E65100")
            else -> aplicarBadge(data.estadoEntrega ?: "No entregable", "#ECEFF1", "#455A64")
        }

        val totalUnidades = items.sumOf { it.cantidad.coerceAtLeast(1) }
        binding.tvCantidadArticulos.text = if (totalUnidades == 1) "1 artículo" else "$totalUnidades artículos"
        renderizarArticulos(items)

        if (venta.subtotal > 0.0 && (venta.total - venta.subtotal) > 0.009) {
            val iva = (venta.total - venta.subtotal).coerceAtLeast(0.0)
            binding.llDesgloseImpuestos.visibility = View.VISIBLE
            binding.tvSubtotalMonto.text = venta.subtotal.formatearMoneda()
            binding.tvIvaMonto.text = iva.formatearMoneda()
        } else {
            binding.llDesgloseImpuestos.visibility = View.GONE
        }

        binding.tvTotalEtiqueta.text = if (data.requiereCobro) "Total a cobrar" else "Total pagado"
        binding.tvTotalMonto.text = venta.total.formatearMoneda()
        binding.tvTotalMonto.setTextColor(
            if (data.requiereCobro) {
                ContextCompat.getColor(requireContext(), R.color.apex_orange)
            } else {
                Color.parseColor("#2E7D32")
            }
        )

        if (!data.puedeEntregar) {
            binding.llSeccionCobro.visibility = View.GONE
            binding.cardAvisoNoEntregable.visibility = View.VISIBLE
            if (data.yaEntregada) {
                binding.cardAvisoNoEntregable.setCardBackgroundColor(Color.parseColor("#E8F5E9"))
                binding.cardAvisoNoEntregable.strokeColor = Color.parseColor("#81C784")
                binding.ivAvisoIcon.setImageResource(R.drawable.ic_check_circle_filled)
                binding.ivAvisoIcon.setColorFilter(Color.parseColor("#2E7D32"))
                binding.tvAvisoTexto.setTextColor(Color.parseColor("#1B5E20"))
                val fechaEnt = if (!venta.entregadoAt.isNullOrBlank()) {
                    " el ${formatearFecha(venta.entregadoAt)}"
                } else {
                    ""
                }
                binding.tvAvisoTexto.text = "Esta compra ya fue entregada$fechaEnt."
            } else {
                binding.tvAvisoTexto.text = "Este ticket no está disponible para entrega en mostrador."
            }
            binding.btnAccionPrincipal.text = "Volver al escáner"
            binding.btnSecundario.visibility = View.GONE
        } else if (data.requiereCobro) {
            binding.cardAvisoNoEntregable.visibility = View.GONE
            binding.llSeccionCobro.visibility = View.VISIBLE
            seleccionarMetodo(METODO_EFECTIVO)
            binding.btnAccionPrincipal.text = "Cobrar ${venta.total.formatearMonedaSinSufijo()} y entregar"
            binding.btnSecundario.visibility = View.VISIBLE
        } else {
            binding.cardAvisoNoEntregable.visibility = View.GONE
            binding.llSeccionCobro.visibility = View.GONE
            binding.btnAccionPrincipal.text = "Confirmar entrega"
            binding.btnSecundario.visibility = View.VISIBLE
        }
    }

    private fun renderizarArticulos(items: List<DetalleVentaItemDto>) {
        binding.llArticulosContainer.removeAllViews()
        if (items.isEmpty()) {
            val tvVacio = TextView(requireContext()).apply {
                text = "Sin artículos detallados"
                setTextColor(ContextCompat.getColor(requireContext(), R.color.apex_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
            binding.llArticulosContainer.addView(tvVacio)
            return
        }

        items.forEachIndexed { idx, item ->
            val fila = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < items.lastIndex) bottomMargin = dp(10)
                }
            }

            val cant = item.cantidad.coerceAtLeast(1)
            val tvCant = TextView(requireContext()).apply {
                text = "${cant}x"
                setTextColor(ContextCompat.getColor(requireContext(), R.color.apex_orange))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                minWidth = dp(32)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FFF4ED"))
                    cornerRadius = dp(8).toFloat()
                }
            }
            fila.addView(tvCant)

            val nombre = item.descripcion?.takeIf { it.isNotBlank() }
                ?: item.producto?.nombre?.takeIf { it.isNotBlank() }
                ?: item.servicio?.nombre?.takeIf { it.isNotBlank() }
                ?: item.tipoMembresia?.nombre?.takeIf { it.isNotBlank() }
                ?: "Artículo"

            val tvNombre = TextView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                    marginEnd = dp(8)
                }
                text = nombre
                setTextColor(ContextCompat.getColor(requireContext(), R.color.apex_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            fila.addView(tvNombre)

            val montoLinea = item.subtotal
                ?: item.precioUnitario?.let { it * cant }
            if (montoLinea != null && montoLinea > 0.0) {
                val tvSubtotal = TextView(requireContext()).apply {
                    text = montoLinea.formatearMonedaSinSufijo()
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.apex_text_primary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(typeface, Typeface.BOLD)
                }
                fila.addView(tvSubtotal)
            }

            binding.llArticulosContainer.addView(fila)
        }
    }

    private fun seleccionarMetodo(codigo: String) {
        metodoSeleccionado = codigo
        binding.tvErrorEntrega.visibility = View.GONE

        aplicarEstiloMetodo(
            card = binding.cardMetodoEfectivo,
            icon = binding.ivMetodoEfectivo,
            label = binding.tvMetodoEfectivo,
            seleccionado = codigo == METODO_EFECTIVO
        )
        aplicarEstiloMetodo(
            card = binding.cardMetodoTarjeta,
            icon = binding.ivMetodoTarjeta,
            label = binding.tvMetodoTarjeta,
            seleccionado = codigo == METODO_TARJETA
        )
        aplicarEstiloMetodo(
            card = binding.cardMetodoTransferencia,
            icon = binding.ivMetodoTransferencia,
            label = binding.tvMetodoTransferencia,
            seleccionado = codigo == METODO_TRANSFERENCIA
        )

        if (codigo == METODO_EFECTIVO) {
            binding.cardEfectivoPanel.visibility = View.VISIBLE
            binding.cardReferenciaPanel.visibility = View.GONE
            actualizarEstadoCambio()
        } else {
            binding.cardEfectivoPanel.visibility = View.GONE
            binding.cardReferenciaPanel.visibility = View.VISIBLE
            if (codigo == METODO_TARJETA) {
                binding.tvReferenciaLabel.text = "Folio / Voucher (opcional)"
                binding.tvReferenciaAyuda.text = "Puedes anotar el folio de autorización de la terminal."
                binding.etReferenciaPago.hint = "Ej. AUT-123456"
            } else {
                binding.tvReferenciaLabel.text = "Referencia de transferencia (opcional)"
                binding.tvReferenciaAyuda.text = "Puedes anotar la clave de rastreo o referencia bancaria."
                binding.etReferenciaPago.hint = "Ej. SPEI-987654"
            }
        }
    }

    private fun aplicarEstiloMetodo(
        card: MaterialCardView,
        icon: ImageView,
        label: TextView,
        seleccionado: Boolean
    ) {
        val orange = ContextCompat.getColor(requireContext(), R.color.apex_orange)
        val secondary = ContextCompat.getColor(requireContext(), R.color.apex_text_secondary)
        val strokeLight = ContextCompat.getColor(requireContext(), R.color.apex_stroke_light)

        if (seleccionado) {
            card.setCardBackgroundColor(Color.parseColor("#FFF4ED"))
            card.strokeColor = orange
            card.strokeWidth = dp(2)
            icon.setColorFilter(orange)
            label.setTextColor(orange)
        } else {
            card.setCardBackgroundColor(ContextCompat.getColor(requireContext(), R.color.white))
            card.strokeColor = strokeLight
            card.strokeWidth = dp(1)
            icon.setColorFilter(secondary)
            label.setTextColor(secondary)
        }
    }

    private fun actualizarEstadoCambio() {
        val total = datosEntrega?.venta?.total ?: 0.0
        val texto = binding.etEfectivoRecibido.text?.toString()?.trim().orEmpty()
        val recibido = leerMonto(texto)

        if (texto.isBlank()) {
            binding.cardCajaCambio.setCardBackgroundColor(Color.parseColor("#F5F6F8"))
            binding.cardCajaCambio.strokeColor = ContextCompat.getColor(requireContext(), R.color.apex_stroke_light)
            binding.tvCambioEtiqueta.text = "Cambio a entregar"
            binding.tvCambioEtiqueta.setTextColor(ContextCompat.getColor(requireContext(), R.color.apex_text_secondary))
            binding.tvCambioValor.text = 0.0.formatearMoneda()
            binding.tvCambioValor.setTextColor(ContextCompat.getColor(requireContext(), R.color.apex_text_secondary))
            binding.tvCambioValor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            return
        }

        val validacion = ValidadorPagoAndroid.validarEfectivo(recibido, total)
        if (!validacion.valido) {
            val faltante = ValidadorPagoAndroid.redondearDosDecimales((total - (recibido ?: 0.0)).coerceAtLeast(0.0))
            binding.cardCajaCambio.setCardBackgroundColor(Color.parseColor("#FFEBEE"))
            binding.cardCajaCambio.strokeColor = Color.parseColor("#EF9A9A")
            binding.tvCambioEtiqueta.text = "Falta para cubrir el total"
            binding.tvCambioEtiqueta.setTextColor(Color.parseColor("#C62828"))
            binding.tvCambioValor.text = faltante.formatearMoneda()
            binding.tvCambioValor.setTextColor(Color.parseColor("#C62828"))
            binding.tvCambioValor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        } else {
            binding.cardCajaCambio.setCardBackgroundColor(Color.parseColor("#E8F5E9"))
            binding.cardCajaCambio.strokeColor = Color.parseColor("#81C784")
            binding.tvCambioEtiqueta.text = "Cambio a entregar"
            binding.tvCambioEtiqueta.setTextColor(Color.parseColor("#1B5E20"))
            binding.tvCambioValor.text = validacion.cambio.formatearMoneda()
            binding.tvCambioValor.setTextColor(Color.parseColor("#2E7D32"))
            binding.tvCambioValor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        }
    }

    private fun ejecutarConfirmacion() {
        if (procesando) return
        val data = datosEntrega ?: return
        val venta = data.venta ?: return
        val total = venta.total

        binding.tvErrorEntrega.visibility = View.GONE

        var montoRecibidoAEnviar: Double? = null
        var cambioCalculado = 0.0
        var referenciaAEnviar: String? = null

        if (data.requiereCobro) {
            if (metodoSeleccionado == METODO_EFECTIVO) {
                val recibido = leerMonto(binding.etEfectivoRecibido.text?.toString())
                val validacion = ValidadorPagoAndroid.validarEfectivo(recibido, total)
                if (!validacion.valido) {
                    actualizarEstadoCambio()
                    mostrarError(
                        validacion.mensajeError
                            ?: "Ingresa el efectivo recibido (mínimo ${total.formatearMoneda()})."
                    )
                    binding.etEfectivoRecibido.requestFocus()
                    return
                }
                montoRecibidoAEnviar = validacion.montoRecibido
                cambioCalculado = validacion.cambio
            } else {
                val ref = binding.etReferenciaPago.text?.toString()?.trim().orEmpty()
                if (ref.isNotBlank()) {
                    referenciaAEnviar = ref
                }
            }
        }

        ocultarTeclado()
        procesando = true
        val textoOriginal = binding.btnAccionPrincipal.text
        binding.btnAccionPrincipal.isEnabled = false
        binding.btnSecundario.isEnabled = false
        binding.btnAccionPrincipal.text = if (data.requiereCobro) {
            "Registrando cobro y entrega…"
        } else {
            "Confirmando entrega…"
        }

        val request = if (data.requiereCobro) {
            ConfirmarEntregaRequest(
                codigoMetodoPago = metodoSeleccionado,
                montoRecibido = montoRecibidoAEnviar,
                referencia = referenciaAEnviar,
                folioVoucher = referenciaAEnviar
            )
        } else {
            ConfirmarEntregaRequest()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val resp = RetrofitClient.empleadoService.confirmarEntregaVenta(
                    ventaId = venta.id,
                    request = request
                )
                if (!isAdded || _binding == null) return@launch

                if (resp.dataExitosa() != null) {
                    mostrarConfirmacionExitosa(
                        folio = venta.folioVenta?.id ?: venta.id,
                        requiereCobro = data.requiereCobro,
                        metodoCodigo = metodoSeleccionado,
                        montoRecibido = montoRecibidoAEnviar,
                        cambio = cambioCalculado,
                        referencia = referenciaAEnviar
                    )
                } else {
                    mostrarError(resp.mensajeDeError() ?: "No se pudo confirmar la entrega.")
                    binding.btnAccionPrincipal.isEnabled = true
                    binding.btnSecundario.isEnabled = true
                    binding.btnAccionPrincipal.text = textoOriginal
                }
            } catch (e: Exception) {
                if (isAdded && _binding != null) {
                    mostrarError(e.mensajeUsuario())
                    binding.btnAccionPrincipal.isEnabled = true
                    binding.btnSecundario.isEnabled = true
                    binding.btnAccionPrincipal.text = textoOriginal
                }
            } finally {
                procesando = false
            }
        }
    }

    private fun mostrarConfirmacionExitosa(
        folio: Int,
        requiereCobro: Boolean,
        metodoCodigo: String,
        montoRecibido: Double?,
        cambio: Double,
        referencia: String?
    ) {
        entregaCompletada = true
        binding.llSeccionCobro.visibility = View.GONE
        binding.tvErrorEntrega.visibility = View.GONE
        binding.cardAvisoNoEntregable.visibility = View.GONE
        binding.cardConfirmacionExito.visibility = View.VISIBLE

        aplicarBadge("Entregado", "#E8F5E9", "#2E7D32")
        binding.tvTotalEtiqueta.text = "Total pagado"
        binding.tvTotalMonto.setTextColor(Color.parseColor("#2E7D32"))

        if (requiereCobro) {
            val metodoNombre = when (metodoCodigo) {
                METODO_EFECTIVO -> "Efectivo"
                METODO_TARJETA -> "Tarjeta"
                METODO_TRANSFERENCIA -> "Transferencia"
                else -> metodoCodigo
            }
            binding.tvConfirmacionTitulo.text = "Cobro y entrega confirmados"
            binding.tvConfirmacionDetalle.text = buildString {
                append("Reserva #$folio cobrada en caja ($metodoNombre) y marcada como entregada.")
                if (metodoCodigo == METODO_EFECTIVO && montoRecibido != null) {
                    append("\nEfectivo recibido: ${montoRecibido.formatearMoneda()}")
                } else if (!referencia.isNullOrBlank()) {
                    append("\nReferencia: $referencia")
                }
            }
            if (metodoCodigo == METODO_EFECTIVO) {
                binding.llResumenCambioEntregado.visibility = View.VISIBLE
                binding.tvCambioConfirmado.text = cambio.formatearMoneda()
            } else {
                binding.llResumenCambioEntregado.visibility = View.GONE
            }
        } else {
            binding.tvConfirmacionTitulo.text = "Entrega confirmada"
            binding.tvConfirmacionDetalle.text = "La compra #$folio quedó marcada como entregada en mostrador."
            binding.llResumenCambioEntregado.visibility = View.GONE
        }

        binding.btnAccionPrincipal.isEnabled = true
        binding.btnAccionPrincipal.text = "Escanear siguiente QR"
        binding.btnSecundario.visibility = View.GONE
        binding.scrollDetalle.smoothScrollTo(0, 0)
    }

    private fun aplicarBadge(texto: String, fondoHex: String, textoHex: String) {
        binding.tvEstadoBadge.text = texto
        binding.tvEstadoBadge.setTextColor(Color.parseColor(textoHex))
        binding.tvEstadoBadge.background = GradientDrawable().apply {
            setColor(Color.parseColor(fondoHex))
            cornerRadius = dp(10).toFloat()
        }
    }

    private fun leerMonto(texto: String?): Double? {
        val limpio = texto?.trim()?.replace(",", ".").orEmpty()
        if (limpio.isBlank()) return null
        return limpio.toDoubleOrNull()?.takeIf { it >= 0.0 }
    }

    private fun mostrarError(mensaje: String) {
        binding.tvErrorEntrega.text = mensaje
        binding.tvErrorEntrega.visibility = View.VISIBLE
    }

    private fun ocultarTeclado() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val token = view?.windowToken ?: binding.etEfectivoRecibido.windowToken
        if (token != null) {
            imm?.hideSoftInputFromWindow(token, 0)
        }
    }

    private fun dp(valor: Int): Int =
        (valor * resources.displayMetrics.density).toInt()

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_DATOS_JSON = "arg_datos_entrega_qr_json"
        private const val METODO_EFECTIVO = "EFECTIVO"
        private const val METODO_TARJETA = "TARJETA"
        private const val METODO_TRANSFERENCIA = "TRANSFERENCIA"

        fun newInstance(data: ValidarEntregaQrResponseDto): EntregaQrDetalleFragment {
            return EntregaQrDetalleFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_DATOS_JSON, Gson().toJson(data))
                }
            }
        }
    }
}
