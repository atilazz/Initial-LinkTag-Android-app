package com.linktag.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SavedLinksAdapter(
    private val onCopy: (SavedLink) -> Unit,
    private val onEdit: (SavedLink) -> Unit,
    private val onDelete: (SavedLink) -> Unit
) : RecyclerView.Adapter<SavedLinksAdapter.ViewHolder>() {

    private val items = mutableListOf<SavedLink>()
    private var categoryNames: Map<String, String> = emptyMap()
    private val dateFormat = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)

    fun submitData(newItems: List<SavedLink>, categories: List<LinkCategory>) {
        items.clear()
        items.addAll(newItems)
        categoryNames = categories.associate { it.id to it.name }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_saved_link, parent, false)
        return ViewHolder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val catName = categoryNames[item.categoryId] ?: "عمومی"
        val dateText = dateFormat.format(Date(item.createdAt))

        holder.tvFormatted.text = item.formattedOutput()
        holder.tvMeta.text = "$catName · ${item.platform.labelFa} · کد ${item.code} · $dateText"

        holder.btnCopy.setOnClickListener { onCopy(item) }
        holder.btnEdit.setOnClickListener { onEdit(item) }
        holder.btnDelete.setOnClickListener { onDelete(item) }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvFormatted: TextView = view.findViewById(R.id.tvItemFormatted)
        val tvMeta: TextView = view.findViewById(R.id.tvItemMeta)
        val btnCopy: ImageButton = view.findViewById(R.id.btnItemCopy)
        val btnEdit: ImageButton = view.findViewById(R.id.btnItemEdit)
        val btnDelete: ImageButton = view.findViewById(R.id.btnItemDelete)
    }
}
