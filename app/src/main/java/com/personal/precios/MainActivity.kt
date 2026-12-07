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

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openBarcodeScanner()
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

        // Support both soft keyboard "Next" and hardware USB/Bluetooth barcode scanners sending Enter
        binding.etCode.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                val currentCode = PriceStorage.normalizeCode(binding.etCode.text?.toString().orEmpty())
                val existing = storage.get(currentCode)
                if (existing != null && existing.name.isNotEmpty()) {
                    focusPriceInput()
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
                focusPriceInput()
                true
            } else {
                false
            }
        }

        binding.etPrice.doAfterTextChanged {
            if (!isUpdatingFieldsProgrammatically) {
                binding.tilPrice.error = null
            }
        }

        binding.etPrice.setOnEditorActionListener { _, actionId, event ->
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
            launchCameraScanner()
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
                PriceStorage.formatCurrency(existing.price)
            )
            binding.btnSave.setText(R.string.action_update)

            if (lastAutoLoadedCode != existing.code) {
                isUpdatingFieldsProgrammatically = true
                binding.etName.setText(existing.name)
                binding.etName.setSelection(existing.name.length)
                binding.etPrice.setText(PriceStorage.formatEditablePrice(existing.price))
                binding.etPrice.setSelection(binding.etPrice.text?.length ?: 0)
                isUpdatingFieldsProgrammatically = false
                lastAutoLoadedCode = existing.code
            }
        } else {
            binding.bannerExisting.visibility = View.GONE
            binding.btnSave.setText(R.string.action_save)

            if (lastAutoLoadedCode != null) {
                isUpdatingFieldsProgrammatically = true
                binding.etName.text?.clear()
                binding.etPrice.text?.clear()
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

        val price = PriceStorage.parsePriceInput(binding.etPrice.text?.toString().orEmpty())
        if (price == null) {
            binding.tilPrice.error = getString(R.string.error_invalid_price)
            focusPriceInput()
            return
        }

        val name = PriceStorage.normalizeName(binding.etName.text?.toString().orEmpty())
        val existed = storage.saveOrUpdate(code, price, name)
        refreshProductList()

        val formattedPrice = PriceStorage.formatCurrency(price)
        val feedback = if (existed) {
            getString(R.string.msg_updated, code, formattedPrice)
        } else {
            getString(R.string.msg_saved, code, formattedPrice)
        }
        showMessage(feedback)

        clearEntryFieldsAndRefocus()
    }

    private fun clearEntryFieldsAndRefocus() {
        lastAutoLoadedCode = null
        isUpdatingFieldsProgrammatically = true
        binding.etCode.text?.clear()
        binding.etName.text?.clear()
        binding.etPrice.text?.clear()
        isUpdatingFieldsProgrammatically = false

        binding.tilCode.error = null
        binding.tilPrice.error = null
        binding.bannerExisting.visibility = View.GONE
        binding.btnSave.setText(R.string.action_save)

        focusCodeInput()
    }

    private fun loadProductForEditing(item: ProductPrice) {
        lastAutoLoadedCode = null
        binding.etCode.setText(item.code)
        binding.etCode.setSelection(item.code.length)
        focusPriceInput()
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

    private fun launchCameraScanner() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            openBarcodeScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openBarcodeScanner() {
        BarcodeScannerDialog(
            contextOwner = this,
            onBarcodeScanned = { scannedCode ->
                binding.root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                lastAutoLoadedCode = null
                binding.etCode.setText(scannedCode)
                binding.etCode.setSelection(scannedCode.length)
                val existing = storage.get(scannedCode)
                if (existing != null && existing.name.isNotEmpty()) {
                    focusPriceInput()
                } else {
                    focusNameInput()
                }
            },
            onError = {
                showMessage(getString(R.string.scanner_error))
            }
        ).show()
    }

    private fun focusCodeInput() {
        binding.etCode.requestFocus()
    }

    private fun focusNameInput() {
        binding.etName.requestFocus()
        binding.etName.setSelection(binding.etName.text?.length ?: 0)
    }

    private fun focusPriceInput() {
        binding.etPrice.requestFocus()
        binding.etPrice.selectAll()
    }

    private fun showMessage(message: String) {
        Snackbar.make(binding.rootContainer, message, Snackbar.LENGTH_SHORT).show()
    }
}
