package com.personal.precios

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemProductPriceBinding
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class ProductPriceAdapter(
    private val onItemClick: (ProductPrice) -> Unit,
    private val onDeleteClick: (ProductPrice) -> Unit
) : ListAdapter<ProductPrice, ProductPriceAdapter.ViewHolder>(DiffCallback) {

    private val dateFormatter = DateFormat.getDateTimeInstance(
        DateFormat.SHORT,
        DateFormat.SHORT,
        Locale.getDefault()
    )

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemProductPriceBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemProductPriceBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ProductPrice) {
            val context = binding.root.context
            val notSet = context.getString(R.string.price_not_set)

            binding.tvItemCode.text = item.code
            if (item.name.isNotEmpty()) {
                binding.tvItemName.visibility = View.VISIBLE
                binding.tvItemName.text = item.name
            } else {
                binding.tvItemName.visibility = View.GONE
                binding.tvItemName.text = ""
            }

            val usdText = item.usd?.let { PriceStorage.formatUsdAmount(it) } ?: notSet
            val bsText = item.bs?.let { PriceStorage.formatBsAmount(it) } ?: notSet
            val copText = item.cop?.let { PriceStorage.formatCopAmount(it) } ?: notSet

            binding.tvItemUsd.text = context.getString(R.string.label_usd_value, usdText)
            binding.tvItemBs.text = context.getString(R.string.label_bs_value, bsText)
            binding.tvItemCop.text = context.getString(R.string.label_cop_value, copText)

            binding.tvItemDate.text = if (item.updatedAt > 0L) {
                dateFormatter.format(Date(item.updatedAt))
            } else {
                ""
            }
            binding.itemCard.setOnClickListener { onItemClick(item) }
            binding.btnDeleteItem.setOnClickListener { onDeleteClick(item) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<ProductPrice>() {
        override fun areItemsTheSame(oldItem: ProductPrice, newItem: ProductPrice): Boolean {
            return oldItem.code == newItem.code
        }

        override fun areContentsTheSame(oldItem: ProductPrice, newItem: ProductPrice): Boolean {
            return oldItem == newItem
        }
    }
}
