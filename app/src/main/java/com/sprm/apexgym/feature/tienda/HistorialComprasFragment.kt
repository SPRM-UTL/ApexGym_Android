package com.sprm.apexgym.feature.tienda

import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.sprm.apexgym.R
import com.sprm.apexgym.core.base.BaseFragment
import com.sprm.apexgym.core.network.api.TransaccionPagoDto
import com.sprm.apexgym.core.network.api.VentaDto
import com.sprm.apexgym.core.network.client.RetrofitClient
import com.sprm.apexgym.core.network.dataExitosa
import com.sprm.apexgym.core.network.formatearFecha
import com.sprm.apexgym.core.network.formatearMonedaSinSufijo
import com.sprm.apexgym.core.session.SessionManager
import com.sprm.apexgym.core.ui.navigateToSubscreen
import com.sprm.apexgym.core.ui.popSeguro
import com.sprm.apexgym.databinding.FragmentHistorialComprasBinding
import com.sprm.apexgym.feature.main.SucursalSelectorBottomSheetFragment
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.Calendar

class HistorialComprasFragment : BaseFragment<FragmentHistorialComprasBinding>() {

    private var ventas: List<VentaDto> = emptyList()
    private var transacciones: List<TransaccionPagoDto> = emptyList()
    private var filtroSeleccionado: String = "Todas"
    private var filtroFechaIso: String? = null
    private var filtroEstadoAvanzado: String? = null
    private var filtroMetodoAvanzado: String? = null
    private var filtroEntregaAvanzado: String? = null
    private var textoBusqueda: String = ""
    private var paginaActual: Int = 1
    private var ultimaSucursalCargada: Int = -1
    private var yaCargoDatos: Boolean = false
    private val chips = mutableListOf<TextView>()
    private val adapter = TransaccionesAdapter()

    override fun getLayoutRes(): Int = R.layout.fragment_historial_compras

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val esEmpleado = SessionManager.esEmpleado(requireContext())
        val sucursalNombre = SessionManager.obtenerSucursalNombre(requireContext()).trim()
        binding.tvHistorialTitle.text = if (esEmpleado && sucursalNombre.isNotBlank()) {
            "Historial de Ventas • $sucursalNombre"
        } else if (esEmpleado) {
            "Historial de Ventas"
        } else {
            "Historial de Compras"
        }
        binding.etSearchPurchases.hint = if (esEmpleado) {
            "Buscar venta, cliente, producto o ticket..."
        } else {
            "Buscar compra, producto o ticket..."
        }

        binding.flBack.setOnClickListener { popSeguro() }
        binding.flFilter.visibility = View.VISIBLE
        binding.flFilter.setOnClickListener { abrirModalFiltrosAvanzados() }
        actualizarIndicadorFiltro()
        binding.swipeRefresh.setColorSchemeResources(R.color.apex_orange)
        binding.swipeRefresh.setOnRefreshListener { cargarTransacciones(silencioso = yaCargoDatos) }

        parentFragmentManager.setFragmentResultListener(
            SucursalSelectorBottomSheetFragment.RESULT_KEY_SUCURSAL_ACTUALIZADA,
            viewLifecycleOwner
        ) { _, _ ->
            actualizarTituloSucursal()
            cargarTransacciones(silencioso = false)
        }

        binding.rvHistorialCompras.layoutManager = LinearLayoutManager(requireContext())
        binding.rvHistorialCompras.adapter = adapter

        binding.btnPaginaAnterior.setOnClickListener {
            if (paginaActual > 1) {
                paginaActual -= 1
                aplicarFiltros()
            }
        }
        binding.btnPaginaSiguiente.setOnClickListener {
            paginaActual += 1
            aplicarFiltros()
        }

        binding.etSearchPurchases.doAfterTextChanged { texto ->
            textoBusqueda = texto?.toString()?.trim().orEmpty()
            paginaActual = 1
            aplicarFiltros()
        }

        construirChips()
        cargarTransacciones()
    }

    private fun actualizarTituloSucursal() {
        val esEmpleado = SessionManager.esEmpleado(requireContext())
        val sucursalNombre = SessionManager.obtenerSucursalNombre(requireContext()).trim()
        binding.tvHistorialTitle.text = if (esEmpleado && sucursalNombre.isNotBlank()) {
            "Historial de Ventas • $sucursalNombre"
        } else if (esEmpleado) {
            "Historial de Ventas"
        } else {
            "Historial de Compras"
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            val actualSucursal = SessionManager.obtenerSucursalId(requireContext())
            if (actualSucursal != ultimaSucursalCargada) {
                actualizarTituloSucursal()
                cargarTransacciones(silencioso = false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (view != null && !isHidden) {
            val actualSucursal = SessionManager.obtenerSucursalId(requireContext())
            if (yaCargoDatos && actualSucursal != ultimaSucursalCargada) {
                actualizarTituloSucursal()
                cargarTransacciones(silencioso = false)
            }
        }
    }

    private fun cargarTransacciones(silencioso: Boolean = false) {
        val esEmpleado = SessionManager.esEmpleado(requireContext())
        ultimaSucursalCargada = SessionManager.obtenerSucursalId(requireContext())
        if (!silencioso || !yaCargoDatos) {
            binding.rvHistorialCompras.visibility = View.GONE
            binding.llPaginacionHistorial.visibility = View.GONE
            binding.llEmptyCompras.visibility = View.VISIBLE
            textoEstado(binding.llEmptyCompras, 1)?.text =
                if (esEmpleado) "Cargando ventas…" else "Cargando compras…"
            textoEstado(binding.llEmptyCompras, 2)?.text = "Consultando los registros del servidor."
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val response = RetrofitClient.empleadoService.obtenerVentas(limite = 100)
                if (!isAdded || view == null) return@launch
                ventas = response.dataExitosa()?.registros.orEmpty()
                yaCargoDatos = true
                transacciones = ventas.map { v ->
                    val primerDetalle = v.detalleVenta?.firstOrNull()
                    val nombreConcepto = primerDetalle?.let {
                        it.descripcion ?: it.producto?.nombre ?: it.servicio?.nombre ?: it.tipoMembresia?.nombre
                    } ?: "Venta #${v.id}"
                    val conceptoFinal = if ((v.detalleVenta?.size ?: 0) > 1) {
                        "$nombreConcepto (+${v.detalleVenta!!.size - 1} más)"
                    } else {
                        nombreConcepto
                    }
                    val proveedor = v.metodoPago?.codigo
                        ?: v.transaccionesPago?.firstOrNull()?.proveedor
                        ?: when (v.metodoPagoId) {
                            1 -> "TERMINAL_MANUAL"
                            2 -> "EFECTIVO"
                            3 -> "TRANSFERENCIA"
                            4 -> "MERCADO_PAGO"
                            else -> "EFECTIVO"
                        }
                    val folioNum = v.folioVenta?.id ?: v.id
                    TransaccionPagoDto(
                        id = v.id,
                        monto = v.total,
                        estado = when (v.estado?.lowercase()) {
                            "completada", "completado", "pagado" -> "APROBADO"
                            "pendiente_pago", "pendiente" -> "PENDIENTE"
                            "cancelada", "cancelado" -> "CANCELADO"
                            else -> v.estado?.uppercase() ?: "APROBADO"
                        },
                        concepto = conceptoFinal,
                        folioVoucher = "APX-${folioNum.toString().padStart(5, '0')}",
                        proveedor = proveedor,
                        createdAt = v.createdAt
                    )
                }
            } catch (_: Exception) {
                if (!isAdded || view == null) return@launch
                ventas = emptyList()
                transacciones = emptyList()
            } finally {
                if (isAdded && view != null) {
                    binding.swipeRefresh.isRefreshing = false
                }
            }

            if (!isAdded || view == null) return@launch
            paginaActual = 1
            aplicarFiltros()
        }
    }

    private fun construirChips() {
        binding.llFilterChips.removeAllViews()
        chips.clear()

        val esEmpleado = SessionManager.esEmpleado(requireContext())
        val opcionesChips = if (esEmpleado) {
            listOf("Todas", "Hoy", "Aprobadas", "Pendientes", "Canceladas")
        } else {
            listOf("Todas", "Por recoger", "Hoy", "Aprobadas", "Pendientes", "Canceladas")
        }

        opcionesChips
            .forEachIndexed { indice, filtro ->
                val chip = TextView(requireContext()).apply {
                    text = filtro
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(18), 0, dp(18), 0)
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(38)
                    ).apply {
                        if (indice > 0) marginStart = dp(8)
                    }
                    setOnClickListener {
                        filtroSeleccionado = filtro
                        paginaActual = 1
                        actualizarEstiloChips()
                        aplicarFiltros()
                    }
                }
                chips.add(chip)
                binding.llFilterChips.addView(chip)
            }

        actualizarEstiloChips()
    }

    private fun actualizarEstiloChips() {
        chips.forEach { chip ->
            if (chip.text.toString().equals(filtroSeleccionado, ignoreCase = true)) {
                chip.setBackgroundResource(R.drawable.bg_chip_selected)
                chip.setTextColor(ContextCompat.getColor(requireContext(), R.color.white))
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip_unselected)
                chip.setTextColor(
                    ContextCompat.getColor(requireContext(), R.color.apex_text_primary)
                )
            }
        }
    }

    private fun actualizarIndicadorFiltro() {
        val activos = !filtroFechaIso.isNullOrBlank() ||
            !filtroEstadoAvanzado.isNullOrBlank() ||
            !filtroMetodoAvanzado.isNullOrBlank() ||
            !filtroEntregaAvanzado.isNullOrBlank()
        val ivFiltro = (binding.flFilter.getChildAt(0) as? ImageView)
        ivFiltro?.setColorFilter(
            ContextCompat.getColor(
                requireContext(),
                if (activos) R.color.apex_orange else R.color.apex_text_primary
            )
        )
    }

    private fun abrirModalFiltrosAvanzados() {
        val ctx = requireContext()
        val dialog = BottomSheetDialog(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
            setBackgroundColor(ContextCompat.getColor(ctx, R.color.white))
        }

        val tvTitulo = TextView(ctx).apply {
            text = "Filtrar historial"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.apex_text_primary))
        }
        root.addView(tvTitulo)

        var fechaTemp = filtroFechaIso
        val tvFechaLabel = TextView(ctx).apply {
            text = "Fecha específica"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.apex_text_secondary))
            setPadding(0, dp(16), 0, dp(6))
        }
        root.addView(tvFechaLabel)

        val rowFecha = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnFecha = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            text = fechaTemp ?: "Elegir día específico"
            isAllCaps = false
            setOnClickListener {
                val cal = Calendar.getInstance()
                fechaTemp?.split("-")?.takeIf { it.size == 3 }?.let { partes ->
                    val y = partes[0].toIntOrNull()
                    val m = partes[1].toIntOrNull()
                    val d = partes[2].toIntOrNull()
                    if (y != null && m != null && d != null) {
                        cal.set(y, m - 1, d)
                    }
                }
                DatePickerDialog(
                    ctx,
                    { _, year, month, dayOfMonth ->
                        fechaTemp = String.format("%04d-%02d-%02d", year, month + 1, dayOfMonth)
                        text = fechaTemp
                    },
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)
                ).show()
            }
        }
        val btnLimpiarFecha = MaterialButton(ctx, null, android.R.attr.borderlessButtonStyle).apply {
            text = "Quitar"
            isAllCaps = false
            setOnClickListener {
                fechaTemp = null
                btnFecha.text = "Elegir día específico"
            }
        }
        rowFecha.addView(btnFecha)
        rowFecha.addView(btnLimpiarFecha)
        root.addView(rowFecha)

        val tvEstadoLabel = TextView(ctx).apply {
            text = "Estado"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.apex_text_secondary))
            setPadding(0, dp(14), 0, dp(6))
        }
        root.addView(tvEstadoLabel)

        val cgEstado = ChipGroup(ctx).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val opcionesEstado = listOf(null to "Todos", "APROBADO" to "Aprobadas", "PENDIENTE" to "Pendientes", "CANCELADO" to "Canceladas")
        opcionesEstado.forEach { (valor, label) ->
            val chip = Chip(ctx).apply {
                text = label
                isCheckable = true
                tag = valor
                isChecked = filtroEstadoAvanzado == valor
            }
            cgEstado.addView(chip)
        }
        root.addView(cgEstado)

        val tvMetodoLabel = TextView(ctx).apply {
            text = "Método de pago"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.apex_text_secondary))
            setPadding(0, dp(14), 0, dp(6))
        }
        root.addView(tvMetodoLabel)

        val cgMetodo = ChipGroup(ctx).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val opcionesMetodo = listOf(
            null to "Todos",
            "EFECTIVO" to "Efectivo",
            "TARJETA" to "Tarjeta",
            "TRANSFERENCIA" to "Transferencia",
            "MERCADO_PAGO" to "Mercado Pago"
        )
        opcionesMetodo.forEach { (valor, label) ->
            val chip = Chip(ctx).apply {
                text = label
                isCheckable = true
                tag = valor
                isChecked = filtroMetodoAvanzado == valor
            }
            cgMetodo.addView(chip)
        }
        root.addView(cgMetodo)

        val esEmpleado = SessionManager.esEmpleado(ctx)
        var cgEntrega: ChipGroup? = null
        if (!esEmpleado) {
            val tvEntregaLabel = TextView(ctx).apply {
                text = "Entrega en mostrador"
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.apex_text_secondary))
                setPadding(0, dp(14), 0, dp(6))
            }
            root.addView(tvEntregaLabel)

            cgEntrega = ChipGroup(ctx).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            val opcionesEntrega = listOf(
                null to "Todas",
                "PENDIENTE_ENTREGA" to "Por recoger (QR)",
                "ENTREGADO" to "Entregadas"
            )
            opcionesEntrega.forEach { (valor, label) ->
                val chip = Chip(ctx).apply {
                    text = label
                    isCheckable = true
                    tag = valor
                    isChecked = filtroEntregaAvanzado == valor
                }
                cgEntrega.addView(chip)
            }
            root.addView(cgEntrega)
        }

        val rowBotones = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(20), 0, 0)
        }
        val btnLimpiar = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            text = "Limpiar todo"
            isAllCaps = false
            setOnClickListener {
                filtroFechaIso = null
                filtroEstadoAvanzado = null
                filtroMetodoAvanzado = null
                filtroEntregaAvanzado = null
                paginaActual = 1
                actualizarIndicadorFiltro()
                aplicarFiltros()
                dialog.dismiss()
            }
        }
        val btnAplicar = MaterialButton(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
            text = "Aplicar"
            isAllCaps = false
            setOnClickListener {
                val idEst = cgEstado.checkedChipId
                val idMet = cgMetodo.checkedChipId
                val idEnt = cgEntrega?.checkedChipId ?: View.NO_ID
                filtroFechaIso = fechaTemp
                filtroEstadoAvanzado = if (idEst != View.NO_ID) cgEstado.findViewById<Chip>(idEst)?.tag as? String else null
                filtroMetodoAvanzado = if (idMet != View.NO_ID) cgMetodo.findViewById<Chip>(idMet)?.tag as? String else null
                filtroEntregaAvanzado = if (cgEntrega != null && idEnt != View.NO_ID) {
                    cgEntrega.findViewById<Chip>(idEnt)?.tag as? String
                } else {
                    null
                }
                paginaActual = 1
                actualizarIndicadorFiltro()
                aplicarFiltros()
                dialog.dismiss()
            }
        }
        rowBotones.addView(btnLimpiar)
        rowBotones.addView(btnAplicar)
        root.addView(rowBotones)

        dialog.setContentView(root)
        dialog.show()
    }

    private fun esPendienteEntregaQr(venta: VentaDto?): Boolean {
        if (venta == null) return false
        val estadoVenta = venta.estado?.trim()?.lowercase().orEmpty()
        val pagada = estadoVenta in setOf("completada", "completado", "pagado")
        val esReservaPendiente = estadoVenta == "pendiente_pago" &&
            (venta.esReservaMostrador || venta.requiereCobro || !venta.codigoQrEntrega.isNullOrBlank())
        val pendienteEntrega = venta.estadoEntrega.equals("PENDIENTE_ENTREGA", ignoreCase = true)
        val tieneQrOFolio = !venta.codigoQrEntrega.isNullOrBlank() || (venta.folioVenta?.id ?: venta.id) > 0
        return (pagada || esReservaPendiente) && pendienteEntrega && tieneQrOFolio
    }

    private fun aplicarFiltros() {
        val hoyIso = LocalDate.now().toString()
        val ventasPorId = ventas.associateBy { it.id }
        val filtradas = transacciones.filter { transaccion ->
            val ventaAsociada = ventasPorId[transaccion.id]
            val fechaItem = transaccion.createdAt?.trim()?.take(10)
            val coincideFiltroRapido = when (filtroSeleccionado) {
                "Por recoger" -> esPendienteEntregaQr(ventaAsociada)
                "Hoy" -> fechaItem == hoyIso
                "Aprobadas" -> transaccion.estado.equals("APROBADO", ignoreCase = true)
                "Pendientes" -> transaccion.estado.equals("PENDIENTE", ignoreCase = true)
                "Canceladas" -> transaccion.estado.equals("CANCELADO", ignoreCase = true)
                else -> true
            }

            val coincideFecha = filtroFechaIso.isNullOrBlank() || fechaItem == filtroFechaIso
            val coincideEstadoAvanzado = filtroEstadoAvanzado.isNullOrBlank() ||
                transaccion.estado.equals(filtroEstadoAvanzado, ignoreCase = true)
            val coincideMetodoAvanzado = when (filtroMetodoAvanzado) {
                "TARJETA" -> transaccion.proveedor.equals("TERMINAL_MANUAL", ignoreCase = true) ||
                    transaccion.proveedor.equals("TARJETA", ignoreCase = true)
                null, "" -> true
                else -> transaccion.proveedor.equals(filtroMetodoAvanzado, ignoreCase = true)
            }
            val coincideEntregaAvanzado = when (filtroEntregaAvanzado) {
                "PENDIENTE_ENTREGA" -> esPendienteEntregaQr(ventaAsociada)
                "ENTREGADO" -> ventaAsociada?.estadoEntrega.equals("ENTREGADO", ignoreCase = true)
                null, "" -> true
                else -> true
            }

            val coincideBusqueda = textoBusqueda.isEmpty() ||
                transaccion.concepto?.contains(textoBusqueda, ignoreCase = true) == true ||
                transaccion.id.toString().contains(textoBusqueda, ignoreCase = true) ||
                transaccion.folioVoucher?.contains(textoBusqueda, ignoreCase = true) == true ||
                transaccion.proveedor?.contains(textoBusqueda, ignoreCase = true) == true ||
                ventaAsociada?.cliente?.nombreCompleto?.contains(textoBusqueda, ignoreCase = true) == true

            coincideFiltroRapido &&
                coincideFecha &&
                coincideEstadoAvanzado &&
                coincideMetodoAvanzado &&
                coincideEntregaAvanzado &&
                coincideBusqueda
        }

        val totalPaginas = ((filtradas.size + TAMANO_PAGINA - 1) / TAMANO_PAGINA).coerceAtLeast(1)
        paginaActual = paginaActual.coerceIn(1, totalPaginas)
        val paginaItems = filtradas.drop((paginaActual - 1) * TAMANO_PAGINA).take(TAMANO_PAGINA)

        adapter.actualizar(paginaItems)

        val vacio = filtradas.isEmpty()
        binding.rvHistorialCompras.visibility = if (vacio) View.GONE else View.VISIBLE
        binding.llEmptyCompras.visibility = if (vacio) View.VISIBLE else View.GONE

        if (!vacio && filtradas.size > TAMANO_PAGINA) {
            binding.llPaginacionHistorial.visibility = View.VISIBLE
            binding.tvInfoPaginacion.text = "Página $paginaActual de $totalPaginas"
            binding.btnPaginaAnterior.isEnabled = paginaActual > 1
            binding.btnPaginaAnterior.alpha = if (paginaActual > 1) 1f else 0.45f
            binding.btnPaginaSiguiente.isEnabled = paginaActual < totalPaginas
            binding.btnPaginaSiguiente.alpha = if (paginaActual < totalPaginas) 1f else 0.45f
        } else {
            binding.llPaginacionHistorial.visibility = View.GONE
        }

        if (!vacio) return

        val esEmpleado = SessionManager.esEmpleado(requireContext())
        if (transacciones.isEmpty()) {
            textoEstado(binding.llEmptyCompras, 1)?.text =
                if (esEmpleado) "No hay ventas registradas" else "No hay compras registradas"
            textoEstado(binding.llEmptyCompras, 2)?.text = if (esEmpleado) {
                "Las ventas cobradas desde la tienda aparecerán aquí."
            } else {
                "Tus compras en tienda aparecerán aquí."
            }
        } else {
            textoEstado(binding.llEmptyCompras, 1)?.text = "Sin resultados"
            textoEstado(binding.llEmptyCompras, 2)?.text =
                "No hay registros que coincidan con el filtro o la búsqueda."
        }
    }

    private fun abrirTicket(transaccion: TransaccionPagoDto) {
        val ventaAsociada = ventas.firstOrNull { it.id == transaccion.id }
        val detalles = ventaAsociada?.detalleVenta
        val itemsJson = if (!detalles.isNullOrEmpty()) {
            JSONArray().apply {
                detalles.forEach { d ->
                    val nombre = d.descripcion
                        ?: d.producto?.nombre
                        ?: d.servicio?.nombre
                        ?: d.tipoMembresia?.nombre
                        ?: "Artículo"
                    put(JSONObject().apply {
                        put("nombre", nombre)
                        put("cantidad", d.cantidad)
                        put("subtotal", d.subtotal ?: (transaccion.monto / detalles.size))
                    })
                }
            }.toString()
        } else null

        val metodoTexto = ventaAsociada?.metodoPago?.nombre?.takeIf { it.isNotBlank() }
            ?: when (transaccion.proveedor?.uppercase()) {
                "EFECTIVO" -> "Efectivo"
                "MERCADO_PAGO" -> "Mercado Pago"
                "TERMINAL_MANUAL", "TARJETA" -> "Terminal / Tarjeta"
                "TRANSFERENCIA" -> "Transferencia bancaria"
                else -> transaccion.proveedor ?: "Efectivo"
            }

        navigateToSubscreen(
            TicketCompraFragment.newInstance(
                transaccion = transaccion,
                itemsJson = itemsJson,
                metodoPago = metodoTexto,
                subtotal = ventaAsociada?.subtotal?.takeIf { it > 0.0 },
                iva = ventaAsociada?.let { v ->
                    if (v.subtotal > 0.0) (v.total - v.subtotal).coerceAtLeast(0.0) else null
                },
                clienteNombre = ventaAsociada?.cliente?.nombreCompleto?.takeIf { it.isNotBlank() },
                empleadoNombre = ventaAsociada?.empleado?.nombreCompleto?.takeIf { it.isNotBlank() },
                codigoQrEntrega = ventaAsociada?.codigoQrEntrega,
                estadoEntrega = ventaAsociada?.estadoEntrega
            )
        )
    }

    private fun etiquetaProveedor(proveedor: String?): String = when (proveedor?.uppercase()) {
        "EFECTIVO" -> "Efectivo"
        "TERMINAL_MANUAL", "TARJETA" -> "Terminal / Tarjeta"
        "MERCADO_PAGO" -> "Mercado Pago"
        "TRANSFERENCIA" -> "Transferencia"
        null -> "Sin método"
        else -> proveedor.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun textoEstado(contenedor: LinearLayout, indice: Int): TextView? =
        contenedor.getChildAt(indice) as? TextView

    private inner class TransaccionesAdapter : RecyclerView.Adapter<TransaccionViewHolder>() {

        private var items: List<TransaccionPagoDto> = emptyList()

        fun actualizar(nuevos: List<TransaccionPagoDto>) {
            items = nuevos
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TransaccionViewHolder {
            val context = parent.context
            val card = MaterialCardView(context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                radius = dp(16).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = ContextCompat.getColor(context, R.color.apex_stroke_light)
            }

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }

            val iconBox = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                setBackgroundResource(R.drawable.bg_icon_circle_orange_outline)
                addView(
                    ImageView(context).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                        setImageResource(R.drawable.ic_shopping_cart)
                        setColorFilter(ContextCompat.getColor(context, R.color.apex_orange))
                    }
                )
            }
            row.addView(iconBox)

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply {
                        marginStart = dp(12)
                        marginEnd = dp(8)
                    }
            }

            val tvConcepto = TextView(context).apply {
                setTextColor(ContextCompat.getColor(context, R.color.apex_text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            infoCol.addView(tvConcepto)

            val tvDetalle = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(3) }
                setTextColor(ContextCompat.getColor(context, R.color.apex_text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            infoCol.addView(tvDetalle)
            row.addView(infoCol)

            val rightCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }

            val tvMonto = TextView(context).apply {
                gravity = Gravity.END
                setTextColor(ContextCompat.getColor(context, R.color.apex_orange))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
            rightCol.addView(tvMonto)

            val tvEstado = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(3) }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, Typeface.BOLD)
            }
            rightCol.addView(tvEstado)
            row.addView(rightCol)

            card.addView(row)
            return TransaccionViewHolder(card, tvConcepto, tvDetalle, tvMonto, tvEstado)
        }

        override fun onBindViewHolder(holder: TransaccionViewHolder, position: Int) {
            val transaccion = items[position]
            val venta = ventas.firstOrNull { it.id == transaccion.id }
            val clienteNombre = venta?.cliente?.nombreCompleto?.takeIf { it.isNotBlank() }

            holder.tvConcepto.text = transaccion.concepto?.takeIf { it.isNotBlank() }
                ?: "Venta #${transaccion.id}"
            holder.tvDetalle.text = buildString {
                if (clienteNombre != null) {
                    append(clienteNombre)
                    append(" • ")
                }
                append(formatearFecha(transaccion.createdAt))
                append(" • ")
                append(etiquetaProveedor(transaccion.proveedor))
            }
            holder.tvMonto.text = transaccion.monto.formatearMonedaSinSufijo()
            val porRecogerQr = esPendienteEntregaQr(venta)
            val requiereCobroReserva = porRecogerQr &&
                (venta?.requiereCobro == true || venta?.estado.equals("pendiente_pago", ignoreCase = true))
            val yaEntregada = venta?.estadoEntrega.equals("ENTREGADO", ignoreCase = true)
            holder.tvEstado.text = when {
                requiereCobroReserva -> "Pagar al recoger • QR"
                porRecogerQr -> "Por recoger • QR"
                yaEntregada && transaccion.estado.equals("APROBADO", ignoreCase = true) -> "Entregado"
                transaccion.estado.equals("APROBADO", ignoreCase = true) -> "Aprobado"
                transaccion.estado.equals("PENDIENTE", ignoreCase = true) -> "Pendiente"
                transaccion.estado.equals("CANCELADO", ignoreCase = true) -> "Cancelado"
                else -> transaccion.estado ?: "—"
            }
            holder.tvEstado.setTextColor(
                when {
                    requiereCobroReserva -> Color.parseColor("#1D4ED8")
                    porRecogerQr -> ContextCompat.getColor(requireContext(), R.color.apex_orange)
                    yaEntregada && transaccion.estado.equals("APROBADO", ignoreCase = true) -> Color.parseColor("#16A34A")
                    transaccion.estado.equals("APROBADO", ignoreCase = true) -> ContextCompat.getColor(requireContext(), R.color.apex_text_secondary)
                    transaccion.estado.equals("PENDIENTE", ignoreCase = true) -> ContextCompat.getColor(requireContext(), R.color.apex_orange)
                    transaccion.estado.equals("CANCELADO", ignoreCase = true) -> Color.parseColor("#DC2626")
                    else -> ContextCompat.getColor(requireContext(), R.color.apex_nav_inactive)
                }
            )
            holder.card.setOnClickListener { abrirTicket(transaccion) }
        }

        override fun getItemCount(): Int = items.size
    }

    private class TransaccionViewHolder(
        val card: MaterialCardView,
        val tvConcepto: TextView,
        val tvDetalle: TextView,
        val tvMonto: TextView,
        val tvEstado: TextView
    ) : RecyclerView.ViewHolder(card)

    private fun dp(valor: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        valor.toFloat(),
        resources.displayMetrics
    ).toInt()

    companion object {
        private const val TAMANO_PAGINA = 10
    }
}
