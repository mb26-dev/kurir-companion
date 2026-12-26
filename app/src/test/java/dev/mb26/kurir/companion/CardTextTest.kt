package dev.mb26.kurir.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Real Shopee and Lazada texts of 26 Dec 2026. */
class CardTextTest {
    private fun card(s: String) = CardText.shopee(s.split(" | "), "To Receive")
    private val meanwell = "MEANWELLelec.th | To Receive | MEAN WELL APV-12-5 LED Power Supply | APV-12-5 / DC5V 2A | x1 | ฿317 | Total 1 item | : | ฿252 | Expected delivery: 29 Dec - 4 Jan | China Parcel has been handed over to the overseas shipping company."

    @Test fun buttonsDoNotChangeACard() {
        assertEquals(card(meanwell), card("$meanwell | Track Order"))
        assertEquals(card(meanwell), card("$meanwell | Order Received | Track Order"))
    }

    @Test fun newsChangesTheSignatureNotTheIdentity() {
        val later = card(meanwell.replace("China Parcel has been handed over to the overseas shipping company.", "Parcel is out for delivery"))!!
        assertEquals(card(meanwell)!!.identity, later.identity)
        assertNotEquals(card(meanwell)!!.signature, later.signature)
    }

    @Test fun lowerHalfOfACardIsNoCard() {
        assertNull(card("x1 | ฿317 | Total 1 item | : | ฿252 | Expected delivery: 29 Dec - 4 Jan | China Parcel has been handed over"))
        assertNull(card("Apacer_32GB (100MB) | x1 | ฿520 | Total 1 item | : | ฿251"))
        assertNull(card("LESTPRO | To Receive | Round Head Nut With Ring | x4 | ฿10"))
    }

    @Test fun moreThanOneItem() {
        val c = card("LESTPRO | To Receive | Round Head Nut | M2.5x6x6 (10 units) | x4 | ฿10 | View More | Total 5 items | : | ฿52 | Expected delivery: 27 Dec | Parcel has arrived at the sorting center")!!
        assertEquals("LESTPRO | To Receive | Round Head Nut | M2.5x6x6 (10 units) | x4 | ฿10 | Total 5 items | : | ฿52", c.identity)
    }

    @Test fun severalCardsAreNoCard() {
        assertNull(card("$meanwell | $meanwell"))
        assertNull(card("My Purchases | To Pay | To Ship | To Receive | $meanwell"))
    }

    @Test fun datesAndRecommendations() {
        val t = "Order Updates\nToday\n06:10\nParcel A\nYesterday\n19:36\nParcel B\nYou May Also Like\nLamp"
        assertEquals("Order Updates\n1 Jan\n06:10\nParcel A\n31 Dec\n19:36\nParcel B", CardText.trackingText(t, LocalDate.of(2027, 1, 1)))
    }

    @Test fun parcelWithTheDriver() {
        assertTrue(CardText.isLive("Parcel is out for delivery"))
        assertTrue(CardText.isLive("[Flash TH TAP] will attempt to deliver your package today."))
        assertTrue(CardText.isLive("Parcel is in the process of being delivered"))
        assertFalse(CardText.isLive("Courier is on the way to pick up the parcel."))
        assertFalse(CardText.isLive(meanwell))
    }

    @Test fun statusOfALazadaCard() {
        assertEquals("In Transit", CardText.lazadaStatus(listOf("To receive", "18", "WHPHous Decoration TH", "In Transit")))
        assertEquals("", CardText.lazadaStatus(listOf("To receive", "18", "WHPHous Decoration TH")))
    }
}
