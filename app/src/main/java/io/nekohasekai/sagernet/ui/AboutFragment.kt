package io.nekohasekai.sagernet.ui

import android.os.Bundle
import android.text.util.Linkify
import android.view.View
import androidx.core.view.doOnPreDraw
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.LayoutAboutBinding
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.update.UpdateActivity
import io.nekohasekai.sagernet.widget.applyListInsets

class AboutFragment : ToolbarFragment(R.layout.layout_about) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val binding = LayoutAboutBinding.bind(view)

        binding.aboutScroll.applyListInsets()
        toolbar?.setTitle(R.string.menu_about)

        binding.license.maxLines = LICENSE_COLLAPSED_MAX_LINES
        var isLicenseExpanded = false
        binding.licenseToggle.setOnClickListener {
            val scrollY = binding.aboutScroll.scrollY
            isLicenseExpanded = !isLicenseExpanded
            binding.license.maxLines = if (isLicenseExpanded) {
                Int.MAX_VALUE
            } else {
                LICENSE_COLLAPSED_MAX_LINES
            }
            binding.licenseIndicator.text = if (isLicenseExpanded) "▲" else "▼"
            binding.aboutScroll.doOnPreDraw {
                binding.aboutScroll.scrollTo(0, scrollY)
            }
        }

        val rows = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        fun row(label: CharSequence, action: (() -> Unit)? = null) {
            if (action == null) {
                rows.addView(android.widget.TextView(requireContext()).apply {
                    text = label
                    setPadding(32, 16, 32, 16)
                    textSize = 16f
                })
            } else {
                rows.addView(com.google.android.material.button.MaterialButton(requireContext()).apply {
                    text = label
                    isAllCaps = false
                    setOnClickListener { action() }
                })
            }
        }
        row("ALink VPN ${SagerNet.appVersionNameForDisplay}")
        if (BuildConfig.IN_APP_UPDATER) row(getString(R.string.update_check)) {
            UpdateActivity.start(requireContext())
        }
        row(getString(R.string.version_x, "ThroneCore") + " " + BuildConfig.THRONE_CORE_REF.take(8)) {
            SagerNet.trySetPrimaryClip(BuildConfig.THRONE_CORE_REF)
        }
        row("Throne for Android · GPLv3") {
            requireContext().launchCustomTab("https://github.com/throneproj/ThroneForAndroid")
        }
        binding.aboutFragmentHolder.addView(rows)

        runOnDefaultDispatcher {
            val license = view.context.assets.open("LICENSE").bufferedReader().readText()
            onMainDispatcher {
                binding.license.text = license
                Linkify.addLinks(binding.license, Linkify.EMAIL_ADDRESSES or Linkify.WEB_URLS)
            }
        }
    }

    companion object {
        private const val LICENSE_COLLAPSED_MAX_LINES = 8
    }

}
