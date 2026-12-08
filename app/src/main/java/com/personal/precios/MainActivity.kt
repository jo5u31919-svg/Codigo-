package com.personal.precios

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.databinding.ActivityMainBinding
import com.google.android.material.snackbar.Snackbar

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var storage: PriceStorage
    private lateinit var adapter: ProductPriceAdapter

    private var lastAutoLoadedCode: String? = null
    private var isUpdatingFieldsProgrammatically = false
    private var allItems: List<ProductPrice> = emptyList()
    private var pendingScanMode: ScanMode = ScanMode.BARCODE

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openCameraScanner(pendingScanMode)
        } else {
            showMessage(getString(R.string.scanner_permission_denied))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = PriceStorage(this)

        setupWindowInsets()
        setupRecyclerView()
        setupInputs()
        setupActions()

        refreshProductList()
        focusCodeInput()
    }

    private fun setupWindowInsets() {
        val baseStart = binding.contentContainer.paddingStart
        val baseEnd = binding.contentContainer.paddingEnd
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val barsAndIme = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            binding.contentContainer.updatePadding(
                left = baseStart + barsAndIme.left,
                top = barsAndIme.top,
                right = baseEnd + barsAndIme.right,
                bottom = barsAndIme.bottom
            )
            insets
        }
    }

    private fun setupRecyclerView() {
        adapter = ProductPriceAdapter(
            onItemClick = { item ->
                loadProductForEditing(item)
            },
            onDeleteClick = { item ->
                deleteProductWithUndo(item)
            }
        )
        binding.rvProducts.layoutManager = LinearLayoutManager(this)
        binding.rvProducts.adapter = adapter
    }

    private fun setupInputs() {
        binding.etCode.doAfterTextChanged { editable ->
            binding.tilCode.error = null
            val code = PriceStorage.normalizeCode(editable?.toString().orEmpty())
            handleCodeLookup(code)
        }

        binding.etCode.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                val currentCode = PriceStorage.normalizeCode(binding.etCode.text?.toString().orEmpty())
                val existing = storage.get(currentCode)
                if (existing != null && existing.name.isNotEmpty()) {
                    focusUsdInput()
                } else {
                    focusNameInput()
                }
                true
            } else {
                false
            }
        }

        binding.etName.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                focusUsdInput()
                true
            } else {
                false
            }
        }

        binding.etPriceUsd.doAfterTextChanged {
            if (!isUpdatingFieldsProgrammatically) {
                clearPriceErrors()
            }
        }
        binding.etPriceBs.doAfterTextChanged {
            if (!isUpdatingFieldsProgrammatically) {
                clearPriceErrors()
            }
        }
        binding.etPriceCop.doAfterTextChanged {
            if (!isUpdatingFieldsProgrammatically) {
                clearPriceErrors()
            }
        }

        binding.etPriceUsd.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                focusBsInput()
                true
            } else {
                false
            }
        }

        binding.etPriceBs.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                focusCopInput()
                true
            } else {
                false
            }
        }

        binding.etPriceCop.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                saveCurrentProduct()
                true
            } else {
                false
            }
        }

        binding.etSearch.doAfterTextChanged {
            applyFilterAndUpdateUi()
        }
    }

    private fun setupActions() {
        binding.btnSave.setOnClickListener {
            saveCurrentProduct()
        }

        binding.btnScan.setOnClickListener {
            launchCameraScanner(ScanMode.BARCODE)
        }

        binding.btnScanOcr.setOnClickListener {
            launchCameraScanner(ScanMode.OCR)
        }

        binding.btnCopyList.setOnClickListener {
            copyListToClipboard()
        }
    }

    private fun handleCodeLookup(code: String) {
        val existing = storage.get(code)
        if (existing != null) {
            binding.bannerExisting.visibility = View.VISIBLE
            binding.tvExistingBanner.text = getString(
                R.string.existing_price_banner,
                PriceStorage.formatSummary(existing)
            )
            binding.btnSave.setText(R.string.action_update)

            if (lastAutoLoadedCode != existing.code) {
                isUpdatingFieldsProgrammatically = true
                binding.etName.setText(existing.name)
                binding.etName.setSelection(existing.name.length)

                val usdText = existing.usd?.let { PriceStorage.formatEditableDecimal(it) }.orEmpty()
                val bsText = existing.bs?.let { PriceStorage.formatEditableDecimal(it) }.orEmpty()
                val copText = existing.cop?.let { PriceStorage.formatEditableCop(it) }.orEmpty()

                binding.etPriceUsd.setText(usdText)
                binding.etPriceUsd.setSelection(usdText.length)
                binding.etPriceBs.setText(bsText)
                binding.etPriceBs.setSelection(bsText.length)
                binding.etPriceCop.setText(copText)
                binding.etPriceCop.setSelection(copText.length)

                isUpdatingFieldsProgrammatically = false
                lastAutoLoadedCode = existing.code
            }
        } else {
            binding.bannerExisting.visibility = View.GONE
            binding.btnSave.setText(R.string.action_save)

            if (lastAutoLoadedCode != null) {
                isUpdatingFieldsProgrammatically = true
                binding.etName.text?.clear()
                binding.etPriceUsd.text?.clear()
                binding.etPriceBs.text?.clear()
                binding.etPriceCop.text?.clear()
                isUpdatingFieldsProgrammatically = false
                lastAutoLoadedCode = null
            }
        }
    }

    private fun saveCurrentProduct() {
        val code = PriceStorage.normalizeCode(binding.etCode.text?.toString().orEmpty())
        if (code.isEmpty()) {
            binding.tilCode.error = getString(R.string.error_empty_code)
            focusCodeInput()
            return
        }

        val rawUsd = binding.etPriceUsd.text?.toString().orEmpty().trim()
        val rawBs = binding.etPriceBs.text?.toString().orEmpty().trim()
        val rawCop = binding.etPriceCop.text?.toString().orEmpty().trim()

        val usd = if (rawUsd.isEmpty()) null else PriceStorage.parsePriceInput(rawUsd)
        if (rawUsd.isNotEmpty() && usd == null) {
            binding.tilPriceUsd.error = getString(R.string.error_invalid_price)
            focusUsdInput()
            return
        }

        val bs = if (rawBs.isEmpty()) null else PriceStorage.parsePriceInput(rawBs)
        if (rawBs.isNotEmpty() && bs == null) {
            binding.tilPriceBs.error = getString(R.string.error_invalid_price)
            focusBsInput()
            return
        }

        val cop = if (rawCop.isEmpty()) null else PriceStorage.parsePriceInput(rawCop)
        if (rawCop.isNotEmpty() && cop == null) {
            binding.tilPriceCop.error = getString(R.string.error_invalid_price)
            focusCopInput()
            return
        }

        if (usd == null && bs == null && cop == null) {
            binding.tilPriceUsd.error = getString(R.string.error_invalid_price)
            showMessage(getString(R.string.error_at_least_one_price))
            focusUsdInput()
            return
        }

        val name = PriceStorage.normalizeName(binding.etName.text?.toString().orEmpty())
        val existed = storage.saveOrUpdate(code = code, usd = usd, bs = bs, cop = cop, name = name)
        refreshProductList()

        val savedSummary = PriceStorage.formatSummary(
            ProductPrice(code = code, usd = usd, bs = bs, cop = cop, updatedAt = 0L, name = name)
        )
        val feedback = if (existed) {
            getString(R.string.msg_updated, code, savedSummary)
        } else {
            getString(R.string.msg_saved, code, savedSummary)
        }
        showMessage(feedback)

        clearEntryFieldsAndRefocus()
    }

    private fun clearEntryFieldsAndRefocus() {
        lastAutoLoadedCode = null
        isUpdatingFieldsProgrammatically = true
        binding.etCode.text?.clear()
        binding.etName.text?.clear()
        binding.etPriceUsd.text?.clear()
        binding.etPriceBs.text?.clear()
        binding.etPriceCop.text?.clear()
        isUpdatingFieldsProgrammatically = false

        binding.tilCode.error = null
        clearPriceErrors()
        binding.bannerExisting.visibility = View.GONE
        binding.btnSave.setText(R.string.action_save)

        focusCodeInput()
    }

    private fun clearPriceErrors() {
        binding.tilPriceUsd.error = null
        binding.tilPriceBs.error = null
        binding.tilPriceCop.error = null
    }

    private fun loadProductForEditing(item: ProductPrice) {
        lastAutoLoadedCode = null
        binding.etCode.setText(item.code)
        binding.etCode.setSelection(item.code.length)
        focusUsdInput()
        showMessage(getString(R.string.msg_code_loaded, item.code))
    }

    private fun deleteProductWithUndo(item: ProductPrice) {
        storage.delete(item.code)
        if (PriceStorage.normalizeCode(binding.etCode.text?.toString().orEmpty()) == item.code) {
            lastAutoLoadedCode = null
            handleCodeLookup(item.code)
        }
        refreshProductList()

        Snackbar.make(
            binding.rootContainer,
            getString(R.string.msg_deleted, item.code),
            Snackbar.LENGTH_LONG
        ).setAction(R.string.action_undo) {
            storage.restore(item)
            refreshProductList()
            val currentCode = PriceStorage.normalizeCode(binding.etCode.text?.toString().orEmpty())
            if (currentCode == item.code) {
                handleCodeLookup(currentCode)
            }
        }.show()
    }

    private fun refreshProductList() {
        allItems = storage.getAll()
        binding.tvSavedHeader.text = getString(R.string.saved_list_header, allItems.size)
        binding.tilSearch.visibility = if (allItems.isNotEmpty()) View.VISIBLE else View.GONE
        applyFilterAndUpdateUi()
    }

    private fun applyFilterAndUpdateUi() {
        val query = binding.etSearch.text?.toString()?.trim().orEmpty()
        val visibleItems = if (query.isEmpty()) {
            allItems
        } else {
            allItems.filter {
                it.code.contains(query, ignoreCase = true) ||
                    it.name.contains(query, ignoreCase = true)
            }
        }

        adapter.submitList(visibleItems)

        if (visibleItems.isEmpty()) {
            binding.rvProducts.visibility = View.GONE
            binding.emptyState.visibility = View.VISIBLE
            if (allItems.isEmpty()) {
                binding.tvEmptyTitle.setText(R.string.empty_title)
                binding.tvEmptySubtitle.setText(R.string.empty_subtitle)
            } else {
                binding.tvEmptyTitle.setText(R.string.empty_search_title)
                binding.tvEmptySubtitle.setText(R.string.empty_search_subtitle)
            }
        } else {
            binding.rvProducts.visibility = View.VISIBLE
            binding.emptyState.visibility = View.GONE
        }
    }

    private fun copyListToClipboard() {
        if (allItems.isEmpty()) {
            showMessage(getString(R.string.msg_empty_copy))
            return
        }
        val plainText = storage.exportAsPlainText(allItems)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.clipboard_label), plainText))
        showMessage(getString(R.string.msg_copied_list, allItems.size))
    }

    private fun launchCameraScanner(mode: ScanMode) {
        pendingScanMode = mode
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            openCameraScanner(mode)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openCameraScanner(mode: ScanMode) {
        BarcodeScannerDialog(
            contextOwner = this,
            initialMode = mode,
            onBarcodeScanned = { scannedCode ->
                binding.root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                lastAutoLoadedCode = null
                binding.etCode.setText(scannedCode)
                binding.etCode.setSelection(scannedCode.length)
                val existing = storage.get(scannedCode)
                if (existing != null && existing.name.isNotEmpty()) {
                    focusUsdInput()
                } else {
                    focusNameInput()
                }
            },
            onOcrScanned = { ocrResult ->
                applyOcrResult(ocrResult)
            },
            onError = {
                showMessage(getString(R.string.scanner_error))
            }
        ).show()
    }

    private fun applyOcrResult(result: OcrConsultorResult) {
        binding.root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        isUpdatingFieldsProgrammatically = true

        // Prevent handleCodeLookup from overwriting newly scanned OCR values if code already exists
        lastAutoLoadedCode = result.code.ifEmpty { null }
        binding.etCode.setText(result.code)
        binding.etCode.setSelection(result.code.length)

        binding.etName.setText(result.name)
        binding.etName.setSelection(result.name.length)

        val usdText = result.usd?.let { PriceStorage.formatEditableDecimal(it) }.orEmpty()
        val bsText = result.bs?.let { PriceStorage.formatEditableDecimal(it) }.orEmpty()
        val copText = result.cop?.let { PriceStorage.formatEditableDecimal(it) }.orEmpty()

        binding.etPriceUsd.setText(usdText)
        binding.etPriceUsd.setSelection(usdText.length)
        binding.etPriceBs.setText(bsText)
        binding.etPriceBs.setSelection(bsText.length)
        binding.etPriceCop.setText(copText)
        binding.etPriceCop.setSelection(copText.length)

        binding.tilCode.error = null
        clearPriceErrors()
        isUpdatingFieldsProgrammatically = false

        when {
            result.code.isEmpty() -> focusCodeInput()
            result.usd == null && result.bs == null && result.cop == null -> focusUsdInput()
            else -> binding.etPriceUsd.requestFocus()
        }

        showMessage(getString(R.string.msg_ocr_loaded))
    }

    private fun focusCodeInput() {
        binding.etCode.requestFocus()
    }

    private fun focusNameInput() {
        binding.etName.requestFocus()
        binding.etName.setSelection(binding.etName.text?.length ?: 0)
    }

    private fun focusUsdInput() {
        binding.etPriceUsd.requestFocus()
        binding.etPriceUsd.selectAll()
    }

    private fun focusBsInput() {
        binding.etPriceBs.requestFocus()
        binding.etPriceBs.selectAll()
    }

    private fun focusCopInput() {
        binding.etPriceCop.requestFocus()
        binding.etPriceCop.selectAll()
    }

    private fun showMessage(message: String) {
        Snackbar.make(binding.rootContainer, message, Snackbar.LENGTH_SHORT).show()
    }
}
