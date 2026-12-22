/*
 * Copyright (c) 2010-2024 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */

package org.openhab.habdroid.ui.preference.fragments

import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import org.openhab.habdroid.R
import org.openhab.habdroid.ui.BasicItemPickerActivity
import org.openhab.habdroid.ui.preference.widgets.ItemPreference
import org.openhab.habdroid.util.PrefKeys

@RequiresApi(Build.VERSION_CODES.R)
class DeviceControlFragment : AbstractSettingsFragment() {
    override val titleResId: Int @StringRes get() = R.string.device_control

    private lateinit var groupPref: ItemPreference
    private val groupPickerCallback = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        result.data?.getStringExtra(BasicItemPickerActivity.EXTRA_ITEM)?.let { groupPref.setItem(it) }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.preferences_device_control)
        groupPref = findPreference(PrefKeys.DEVICE_CONTROL_GROUP)!!
        groupPref.setOnPreferenceClickListener {
            val intent = BasicItemPickerActivity.createIntent(
                it.context,
                groupPref.itemName,
                hideReadOnly = false,
                selectItemOnly = true,
                showOnlyGroups = true
            )
            groupPickerCallback.launch(intent)
            true
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            preferenceScreen.removePreferenceRecursively(PrefKeys.DEVICE_CONTROL_AUTH_REQUIRED)
        }
    }
}
