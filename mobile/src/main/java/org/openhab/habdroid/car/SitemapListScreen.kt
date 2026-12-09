/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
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

package org.openhab.habdroid.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import org.openhab.habdroid.R
import org.openhab.habdroid.model.Sitemap

/**
 * Lets the user pick a sitemap when none is configured for the car or the configured one doesn't exist.
 */
class SitemapListScreen(
    carContext: CarContext,
    private val sitemaps: List<Sitemap>,
    private val onSitemapSelected: (sitemap: Sitemap) -> Unit
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setStartHeaderAction(Action.APP_ICON)
            .setTitle(carContext.getString(R.string.car_select_sitemap))
            .build()

        val itemsBuilder = ItemList.Builder()
        sitemaps.forEach { sitemap ->
            val row = Row.Builder()
                .setTitle(sitemap.label.ifEmpty { sitemap.name })
                .setOnClickListener { onSitemapSelected(sitemap) }
                .build()
            itemsBuilder.addItem(row)
        }

        return ListTemplate.Builder()
            .setHeader(header)
            .setSingleList(itemsBuilder.build())
            .build()
    }
}
