package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutAlinkPolicyBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.widget.EditText
import android.widget.LinearLayout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class AlinkPolicyFragment : ToolbarFragment(R.layout.layout_alink_policy) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val binding = LayoutAlinkPolicyBinding.bind(view)
        binding.lockdown.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
        }
        binding.probes.setOnClickListener { editProbes() }
        binding.channel.setOnClickListener { editChannel() }
    }

    private fun editChannel() {
        val context = requireContext()
        val input = EditText(context).apply {
            setSingleLine()
            setHint(R.string.alink_channel_hint)
            setText(DataStore.alinkUpdateUrl)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.alink_channel)
            .setView(input)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = input.text.toString().trim()
            if (url.isNotEmpty() && runCatching {
                    io.nekohasekai.sagernet.update.SignedManifestProvider.secureUrl(url)
                }.isFailure) {
                input.error = getString(R.string.alink_channel_hint)
                return@setOnClickListener
            }
            DataStore.alinkUpdateUrl = url
            dialog.dismiss()
        }
    }

    private fun editProbes() {
        val context = requireContext()
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 8)
        }
        fun field(hint: String, value: String) = EditText(context).also {
            it.hint = hint
            it.setSingleLine()
            it.setText(value)
            fields.addView(it)
        }
        val ruUrl = field("RU HTTPS URL", DataStore.alinkRuProbe)
        val ruIp = field("RU IPv4", DataStore.alinkRuIp)
        val globalUrl = field("GLOBAL HTTPS URL", DataStore.alinkGlobalProbe)
        val globalIp = field("GLOBAL IPv4", DataStore.alinkGlobalIp)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.alink_probes).setView(fields)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val urls = listOf(ruUrl, globalUrl).map { field ->
                field.text.toString().trim().takeIf { it.toHttpUrlOrNull()?.isHttps == true }
            }
            val ips = listOf(ruIp, globalIp).map { AlinkHealth.ipv4(it.text.toString(), false) }
            if (urls.any { it == null } || ips.any { it == null }) {
                (activity as? MainActivity)?.snackbar(R.string.alink_probes_invalid)?.show()
                return@setOnClickListener
            }
            DataStore.alinkRuProbe = requireNotNull(urls[0])
            DataStore.alinkGlobalProbe = requireNotNull(urls[1])
            DataStore.alinkRuIp = requireNotNull(ips[0])
            DataStore.alinkGlobalIp = requireNotNull(ips[1])
            dialog.dismiss()
        }
    }
}
