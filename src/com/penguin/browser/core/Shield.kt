/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

/** Stops requests that a page makes to known advertising and tracking companies. */
object Shield {
    private val hosts =
        """
        2mdn.net 33across.com 360yield.com 3lift.com adcolony.com addthis.com adform.net adgrx.com adjust.com
        admanmedia.com admixer.net adnxs.com adroll.com adsafeprotected.com adsrvr.org adsymptotic.com adtechus.com
        advertising.com agkn.com amazon-adsystem.com amplitude.com app-measurement.com applovin.com appsflyer.com
        atdmt.com bat.bing.com bidswitch.net bizographics.com bluekai.com bounceexchange.com branch.io brealtime.com
        casalemedia.com chartbeat.com chartbeat.net clarity.ms clevertap.com clicktale.net connect.facebook.net
        contextweb.com crazyegg.com criteo.com criteo.net crwdcntrl.net demdex.net doubleclick.net doubleverify.com
        dotomi.com everesttech.net exelator.com exponential.com eyeota.net fullstory.com fwmrm.net
        google-analytics.com googleadservices.com googlesyndication.com googletagmanager.com googletagservices.com
        gumgum.com heapanalytics.com hotjar.com hotjar.io id5-sync.com imrworldwide.com indexww.com inmobi.com
        inspectlet.com intentiq.com iponweb.net krxd.net kissmetrics.com liadm.com lijit.com liveramp.com loopme.me
        luckyorange.com mathtag.com media.net mgid.com mixpanel.com mmstat.com moatads.com mopub.com mouseflow.com
        nr-data.net omnitagjs.com omtrdc.net onetag-sys.com openx.net outbrain.com pardot.com permutive.com
        popads.net propellerads.com pubmatic.com px.ads.linkedin.com quantcount.com quantserve.com
        revcontent.com rlcdn.com rubiconproject.com sail-horizon.com scorecardresearch.com segment.com segment.io
        serving-sys.com sharethis.com sharethrough.com simpli.fi sitescout.com smaato.net smartadserver.com
        snap.licdn.com sonobi.com spotxchange.com stackadapt.com taboola.com tapad.com teads.tv
        analytics.tiktok.com analytics.twitter.com ads-twitter.com tremorhub.com tribalfusion.com truste.com
        turn.com undertone.com unrulymedia.com w55c.net webengage.com yieldlab.net yieldmo.com zedo.com
        zemanta.com
        """
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .toHashSet()

    /** The list in the form that WebKit compiles. */
    fun rules(): String =
        hosts.sorted().joinToString(",", "[", "]") {
            val h = it.replace(".", "\\\\.")
            """{"trigger":{"url-filter":"^[^:]+://+([^:/]+\\.)?$h[:/]","unless-domain":["*$it"]},"action":{"type":"block"}}"""
        }

    fun blocks(host: String, page: String): Boolean {
        var h = host.lowercase()
        while (true) {
            if (h in hosts) return !(page == h || page.endsWith(".$h"))
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }
}
