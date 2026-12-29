/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

/** Sorts tabs into rough subjects from their address and title, on the phone. */
enum class Topic(val label: String, words: String) {
    CODE("Code and tools", "github gitlab stackoverflow developer developers docs api sdk rom firmware sourceforge npm maven kernel android linux"),
    WATCH("Watching", "youtube netflix hotstar primevideo twitch vimeo movie film trailer episode video"),
    LISTEN("Music", "spotify soundcloud gaana jiosaavn music song album lyrics"),
    SHOP("Shopping", "amazon flipkart ebay myntra olx shop store buy price cart deals"),
    NEWS("News", "news ndtv bbc cnn reuters guardian times thehindu hindustantimes"),
    TRAVEL("Travel", "flight hotel booking makemytrip airbnb irctc maps trip travel airline"),
    FOOD("Food", "zomato swiggy recipe recipes restaurant food cooking"),
    PLAY("Games", "game games roblox steam playstation xbox gta"),
    TALK("Social", "facebook instagram reddit twitter linkedin whatsapp discord telegram"),
    LEARN("Reading up", "wikipedia wiki guide tutorial learn course university britannica");

    private val words = words.split(' ').toSet()

    companion object {
        fun of(tab: Tab): Topic? {
            val said = (Address.host(tab.url) + " " + tab.title).lowercase().split(Regex("[^\\p{L}\\p{N}]+")).toSet()
            return entries.maxByOrNull { t -> t.words.count { it in said } }?.takeIf { t -> t.words.any { it in said } }
        }
    }
}
