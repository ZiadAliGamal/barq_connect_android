// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect

import android.content.Context
import org.barqos.connect.protocol.DeviceType
import org.barqos.connect.protocol.Identity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36], qualifiers = "de-rDE")
class LanguagesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the app begins in English on every phone`() {
        assertEquals("en", Languages.chosen(context))
        assertEquals("Settings", Languages.speaking(context).getString(R.string.settings))
    }

    @Test
    fun `a computer's language is offered once, and only when it is another one`() {
        assertEquals("ar", Languages.offer(context, "ar-EG"))
        assertEquals("ar", Languages.offer(context, "ar-EG-u-nu-latn"))
        assertNull(Languages.offer(context, "en-GB"))
        assertNull(Languages.offer(context, "tlh"))
        assertNull(Languages.offer(context, null))
        Languages.keep(context, "ar")
        assertNull(Languages.offer(context, "ar-SA"))
        assertEquals("de", Languages.offer(context, "de-AT"))
    }

    @Test
    fun `what was picked stays, and the phone's own language can be picked`() {
        Languages.set(context, "ar")
        Languages.start(context)
        assertEquals("ar", Languages.chosen(context))
        assertEquals("en", Languages.offer(context, "en-US"))
        Languages.set(context, Languages.PHONE)
        Languages.start(context)
        assertEquals(Languages.PHONE, Languages.chosen(context))
        assertEquals("de", Languages.locale(context).language)
    }

    @Test
    fun `letters decide in Chinese, regions do not elsewhere`() {
        val tags = listOf("zh-CN", "zh-TW", "zh-HK", "pt", "he", "sr", "sr-Latn")
        assertEquals("zh-HK", Languages.match(tags, "zh-Hant-HK"))
        assertEquals("zh-TW", Languages.match(tags, "zh-Hant-TW"))
        assertEquals("zh-CN", Languages.match(tags, "zh-Hans-SG"))
        assertEquals("pt", Languages.match(tags, "pt-BR"))
        assertEquals("he", Languages.match(tags, "iw-IL"))
        assertEquals("sr-Latn", Languages.match(tags, "sr-Latn-RS"))
        assertNull(Languages.match(tags, "ja-JP"))
    }

    @Test
    fun `every language of the list has its texts, and a name of its own`() {
        val all = Languages.all(context)
        assertTrue("en" in all && "ar" in all)
        val english = Languages.speaking(context, "en").getString(R.string.language_ask_text)
        for (tag in all - "en") assertNotEquals(tag, english, Languages.speaking(context, tag).getString(R.string.language_ask_text))
        assertEquals("العربية", Languages.nameOf("ar"))
    }

    @Test
    fun `the language goes along with the identity after TLS, and nonsense is left out`() {
        val identity = Identity("a".repeat(32), "PC", DeviceType.DESKTOP, 8, emptyList(), emptyList(), "ar-EG")
        assertEquals("ar-EG", Identity.fromPacket(identity.toPacket()).language)
        assertEquals("ar-EG-u-nu-latn", Identity.fromPacket(identity.copy(language = "ar-EG-u-nu-latn").toPacket()).language)
        assertNull(Identity.fromPacket(identity.copy(language = "no such; language").toPacket()).language)
        assertNull(Identity.fromPacket(identity.toDiscoveryPacket(1716)).language)
    }
}
