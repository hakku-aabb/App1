package com.jarvis.macroapp

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.macroapp.data.Macro
import com.jarvis.macroapp.data.MacroActionData
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MacroAdapter(
    private val onPlay: (Macro) -> Unit,
    private val onDelete: (Macro) -> Unit
) : ListAdapter<Macro, MacroAdapter.ViewHolder>(DIFF_CALLBACK) {

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<Macro>() {
            override fun areItemsTheSame(a: Macro, b: Macro) = a.id == b.id
            override fun areContentsTheSame(a: Macro, b: Macro) = a == b
        }
        private val gson = Gson()
        private val dateFormat = SimpleDateFormat("MM/dd HH:mm", Locale.KOREA)
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tvMacroName)
        val tvInfo: TextView = view.findViewById(R.id.tvMacroInfo)
        val tvDate: TextView = view.findViewById(R.id.tvMacroDate)
        val btnPlay: ImageButton = view.findViewById(R.id.btnPlay)
        val btnDelete: ImageButton = view.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_macro, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val macro = getItem(position)
        val actionCount = try {
            val type = object : TypeToken<List<MacroActionData>>() {}.type
            val list: List<MacroActionData> = gson.fromJson(macro.actionsJson, type)
            list.size
        } catch (e: Exception) { 0 }

        holder.tvName.text = macro.name
        holder.tvInfo.text = "동작 ${actionCount}개"
        holder.tvDate.text = dateFormat.format(Date(macro.createdAt))
        holder.btnPlay.setOnClickListener { onPlay(macro) }
        holder.btnDelete.setOnClickListener { onDelete(macro) }
    }
}
