// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect.ui

import android.Manifest
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.barqos.connect.Languages
import org.barqos.connect.LinkService
import org.barqos.connect.R
import org.barqos.connect.connect
import org.barqos.connect.device.PairingStep
import org.barqos.connect.device.Pc

/** The computers this phone knows or sees, and the pairing with a new one. */
class MainActivity : Window() {
    private val registry by lazy { connect.registry }
    private val adapter = PcAdapter(::onOpen, ::onMain, ::onSecond)
    private var question: Dialog? = null
    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onPermissions() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        setContentView(R.layout.activity_main)
        padForSystemBars(findViewById(R.id.root))
        findViewById<RecyclerView>(R.id.pcs).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@MainActivity.adapter
        }
        findViewById<View>(R.id.add_button).setOnClickListener { askAddress() }
        findViewById<View>(R.id.settings_button).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        findViewById<View>(R.id.allow_button).setOnClickListener { askPermissions.launch(missingPermissions()) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { registry.pcs.collect(::show) }
                launch {
                    registry.events.collect { event ->
                        event.message(this@MainActivity)?.let { Snackbar.make(findViewById(R.id.root), it, Snackbar.LENGTH_LONG).show() }
                    }
                }
            }
        }
        if (savedInstanceState == null && missingPermissions().isNotEmpty()) askPermissions.launch(missingPermissions())
    }

    override fun onStart() {
        super.onStart()
        onPermissions()
    }

    private fun missingPermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        if (needsNetworkPermission()) add(LOCAL_NETWORK)
    }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    private fun needsNetworkPermission() = Build.VERSION.SDK_INT >= ANDROID_17

    /** Without the network permission Android 17 lets no packet through, so the link waits for it. */
    private fun onPermissions() {
        val isAllowed = LOCAL_NETWORK !in missingPermissions()
        findViewById<View>(R.id.permission_card).isVisible = !isAllowed
        if (isAllowed) LinkService.start(this)
        show(registry.pcs.value)
    }

    override fun onDestroy() {
        question?.dismiss()
        super.onDestroy()
    }

    private fun show(pcs: List<Pc>) {
        askLanguage(pcs)
        adapter.submitList(pcs)
        findViewById<View>(R.id.empty).isVisible = pcs.isEmpty() && LOCAL_NETWORK !in missingPermissions()
    }

    /** A computer that speaks another language: does the app want to as well? Asked once for each language. */
    private fun askLanguage(pcs: List<Pc>) {
        if (question?.isShowing == true) return
        for (pc in pcs.filter { it.isPaired && it.isConnected }) {
            val theirs = Languages.offer(this, pc.language) ?: continue
            val name = Languages.nameOf(theirs)
            val mine = Languages.nameOf(Languages.locale(this).toLanguageTag())
            // Who does not read the one may read the other.
            val again = Languages.speaking(this, theirs).getString(R.string.language_ask, name)
            question = MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.language_ask, name))
                .setMessage(getString(R.string.language_ask_text, pc.name, name, mine) + "\n\n" + again)
                .setPositiveButton(name) { _, _ -> Languages.set(this, theirs) }
                .setNegativeButton(getString(R.string.language_keep, mine)) { _, _ -> Languages.keep(this, theirs) }
                .setCancelable(false)
                .show()
            return
        }
    }

    private fun onOpen(pc: Pc) {
        if (pc.isPaired && pc.isConnected) startActivity(RemoteActivity.intent(this, pc.id))
    }

    private fun onMain(pc: Pc) = when {
        pc.pairing == PairingStep.PC_IS_ASKING -> registry.acceptPairing(pc.id)
        pc.pairing == PairingStep.NONE && !pc.isPaired -> registry.requestPairing(pc.id)
        else -> onOpen(pc)
    }

    private fun onSecond(pc: Pc) {
        if (pc.pairing != PairingStep.NONE) registry.cancelPairing(pc.id) else confirmUnpair(pc)
    }

    private fun confirmUnpair(pc: Pc) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.unpair_title, pc.name))
            .setMessage(R.string.unpair_text)
            .setPositiveButton(R.string.unpair) { _, _ -> registry.unpair(pc.id) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** For networks that keep devices from finding each other, and for a VPN. */
    private fun askAddress() {
        val field = LayoutInflater.from(this).inflate(R.layout.dialog_address, null)
        val input = field.findViewById<EditText>(R.id.address)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_by_address)
            .setView(field)
            .setPositiveButton(R.string.connect) { _, _ -> connect.links.announceTo(input.text.toString().trim()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private companion object {
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val ANDROID_17 = 37
    }
}

private class PcAdapter(
    private val onOpen: (Pc) -> Unit,
    private val onMain: (Pc) -> Unit,
    private val onSecond: (Pc) -> Unit,
) : ListAdapter<Pc, PcAdapter.Holder>(Diff) {
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val name: TextView = view.findViewById(R.id.name)
        val status: TextView = view.findViewById(R.id.status)
        val code: TextView = view.findViewById(R.id.code)
        val main: TextView = view.findViewById(R.id.main_button)
        val second: TextView = view.findViewById(R.id.second_button)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val holder = Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_pc, parent, false))
        fun pc() = currentList.getOrNull(holder.bindingAdapterPosition)
        holder.itemView.setOnClickListener { pc()?.let(onOpen) }
        holder.main.setOnClickListener { pc()?.let(onMain) }
        holder.second.setOnClickListener { pc()?.let(onSecond) }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val pc = getItem(position)
        val context = holder.itemView.context
        holder.icon.setImageResource(pc.icon())
        holder.icon.isActivated = pc.isPaired && pc.isConnected
        holder.name.text = pc.name
        holder.status.text = when {
            pc.pairing == PairingStep.PC_IS_ASKING -> context.getString(R.string.pair_asking)
            pc.pairing == PairingStep.WAITING_FOR_PC -> context.getString(R.string.pair_waiting)
            !pc.isPaired -> context.getString(R.string.pair_ready)
            !pc.isConnected -> context.getString(R.string.not_connected)
            pc.battery != null -> context.getString(R.string.connected_battery, percentText(pc.battery.percent))
            else -> context.getString(R.string.connected)
        }
        holder.code.isVisible = pc.code != null
        holder.code.text = pc.code
        holder.main.setText(
            when {
                pc.pairing == PairingStep.PC_IS_ASKING -> R.string.accept
                !pc.isPaired -> R.string.pair
                else -> R.string.control
            }
        )
        holder.main.isVisible = pc.pairing != PairingStep.WAITING_FOR_PC && (!pc.isPaired || pc.isConnected)
        holder.second.isVisible = pc.isPaired || pc.pairing != PairingStep.NONE
        holder.second.setText(if (pc.isPaired) R.string.unpair else R.string.cancel)
        holder.itemView.isClickable = pc.isPaired && pc.isConnected
    }

    private object Diff : DiffUtil.ItemCallback<Pc>() {
        override fun areItemsTheSame(old: Pc, new: Pc) = old.id == new.id
        override fun areContentsTheSame(old: Pc, new: Pc) = old == new
    }
}
