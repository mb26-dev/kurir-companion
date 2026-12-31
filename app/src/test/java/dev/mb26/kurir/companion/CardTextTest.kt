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

    private val microSd = "MemoryME | To Receive | (Express Delivery) APACER Micro SDcard 32/64/128GB | Apacer_32GB (100MB) | x1 | ฿520 | ฿359 | Total 1 item | : | ฿251 | Expected delivery: 26 Dec | Parcel is in the process of being delivered"
    private val microSdDelivered = "MemoryME | Delivered | (Express Delivery) APACER Micro SDcard 32/64/128GB | Apacer_32GB (100MB) | x1 | ฿520 | ฿359 | Total 1 item | : | ฿251 | Delivered on 26 Dec | Return/Refund | Order Received"

    @Test fun deliveredCardInTheToReceiveList() {
        val c = card(microSdDelivered)!!
        assertTrue(c.delivered)
        assertFalse(card(microSd)!!.delivered)
        // Still recognised as the order that was read while it was on its way.
        assertEquals(card(microSd)!!.identity, c.identity)
        assertNotEquals(card(microSd)!!.signature, c.signature)
    }

    @Test fun cardInTheCompletedList() {
        val done = microSdDelivered.replace("| Delivered |", "| Completed |").replace("Delivered on 26 Dec", "Rate by 14 Jan to earn 5.2 Coins")
        val c = CardText.shopee(done.split(" | "), "Completed")!!
        assertTrue(c.delivered)
        assertEquals(card(microSd)!!.identity, c.identity)
        assertFalse(CardText.shopee("ohogadget | Completed | ESP32-C6 Case | Orange | Refunded | x1 | ฿69 | Total 1 item | : | ฿69".split(" | "), "Completed")!!.delivered)
    }

    @Test fun deliveredAndOpenCardTogetherAreNoCard() {
        assertNull(card("$microSdDelivered | $meanwell"))
    }

    @Test fun oneScreenDownNeverSkipsACard() {
        // Portrait and landscape of the test tablet, tallest card 673 px.
        for (list in listOf(2414, 1334)) {
            val step = CardText.scrollStep(list, 673)
            assertTrue("$step of $list", step in 200..(list - 673))
        }
        assertTrue(CardText.scrollStep(1334, 0) <= 1334 / 2)
        assertTrue(CardText.scrollStep(1334, 1300) >= 200)
    }

    @Test fun whichDeliveredCardsAreReported() {
        // A sync from Home Assistant names the open orders: only those matter.
        assertTrue(CardText.reportDelivered(known = listOf("A"), wanted = setOf("A", "B")))
        assertFalse(CardText.reportDelivered(known = listOf("C"), wanted = setOf("A", "B")))
        // The button in the app names none: every delivered order counts, Home Assistant knows which one is open.
        assertTrue(CardText.reportDelivered(known = listOf("C"), wanted = emptySet()))
        assertTrue(CardText.reportDelivered(known = emptyList(), wanted = setOf("A")))
        // Yesterday's delivery is done: the button does not open it again.
        assertFalse(CardText.reportDelivered(known = listOf("C"), wanted = emptySet(), done = setOf("C")))
        assertTrue(CardText.reportDelivered(known = listOf("C", "D"), wanted = emptySet(), done = setOf("C")))
        // Home Assistant still waits for it: report it once more.
        assertTrue(CardText.reportDelivered(known = listOf("A"), wanted = setOf("A"), done = setOf("A")))
    }

    @Test fun imageNamesAreNoProducts() {
        // Lazada, 28 Dec 2026: the picture above the salmon oil.
        assertTrue(CardText.isImageName("e579c5b3-98d8-42b3-8ca5-aaddbfef1878_ALL-104-52"))
        assertTrue(CardText.isImageName("149ed0eabff616955a7aba5cd9aa8d7f-168-52"))
        assertTrue(CardText.isImageName("S2df4f5b06ac945fb91cf3103b7ab5e5aA.jpg_240x240q75.jpg_"))
        assertFalse(CardText.isImageName("Pari 100% Genuine Salmon Oil, Premium Quality"))
    }

    @Test fun newOrderHasNoDeliveryPage() {
        // Lazada, 28 Dec 2026: "Seller to Pack" shows only the promised date, a tap on it does nothing.
        assertTrue(CardText.noDeliveryPage("Get by 30 Dec-02 Jan"))
        assertFalse(CardText.noDeliveryPage("26 Dec-26 Dec Departed from Logistics FacilityGet by 29 Dec-04 Jan"))
        assertFalse(CardText.noDeliveryPage("Seller handles the delivery for your order. Contact seller for more delivery details."))
    }

    @Test fun cancelledCardIsReadOnce() {
        // The old cancelled order has the same product as the new open one.
        assertEquals(CardText.Cancelled.OPEN, CardText.cancelled(known = emptyList(), wanted = setOf("NEW"), nameMatches = true))
        assertEquals(CardText.Cancelled.SKIP, CardText.cancelled(known = listOf("OLD"), wanted = setOf("NEW"), nameMatches = true))
        assertEquals(CardText.Cancelled.REPORT, CardText.cancelled(known = listOf("OLD"), wanted = setOf("OLD"), nameMatches = true))
        assertEquals(CardText.Cancelled.SKIP, CardText.cancelled(known = emptyList(), wanted = setOf("NEW"), nameMatches = false))
    }

    @Test fun lazadaOrderNumberIsInTheList() {
        // Lazada, 28 Dec 2026: element ids of the order list.
        assertEquals("1145014509596610", CardText.lazadaOrder("orderShop_ORDERLOGIC_1145014509596610_2505943_FO048213576544769"))
        assertNull(CardText.lazadaOrder("orderDeliveryInfo_OrderList_ORDERLOGIC_1145014509596610_2505943_FO048213576544769"))
        assertNull(CardText.lazadaOrder("TO_RECEIVE"))
        assertNull(CardText.lazadaOrder(null))
    }

    private val oil = "\u3000\u3000 Pari 100% Genuine Salmon Oil, Premium Quality, for Dogs and Cats"
    private fun block(status: String, event: String?, product: String = oil) = CardText.lazada(
        listOfNotNull(
            "58eb1a60eb155faeaacb8869e99a5a6e-60-60", "PR. salmon oil for pet 0834649365", status,
            "O1CN01FWDyEK1WJnI5tJ7qK_!!6000000002768-2-tps-96-96", event,
            "aecf9ff5b7d6183a4c85393b19b0a288.jpg_240x240q75.jpg_", product, "250 ml",
            "30 Days Free Returns1 Month Warranty by Seller", "฿369.00", "Qty:1", "Total(1 Item):฿249.00",
        )
    )

    @Test fun lazadaBlock() {
        val c = block("Packed", "28 Dec-28 Dec Order will be handed over to [Flash TH TAP] soonGet by 30 Dec-02 Jan")
        assertEquals("Packed", c.status)
        assertEquals("28 Dec-28 Dec Order will be handed over to [Flash TH TAP] soon", c.news)
        assertEquals("Pari 100% Genuine Salmon Oil, Premium Quality, for Dogs and Cats", c.product)
        assertEquals("Product: ${c.product} | 28 Dec-28 Dec Order will be handed over to [Flash TH TAP] soonGet by 30 Dec-02 Jan", c.entry)
        assertFalse(c.cancelled || c.delivered || c.noPage)
    }

    @Test fun lazadaPromisedDateIsNoNews() {
        val a = block("In Transit", "28 Dec-28 Dec Package has arrived at the delivery facility!Get by 28 Dec-29 Dec")
        val b = block("In Transit", "28 Dec-28 Dec Package has arrived at the delivery facility!Get by 28 Dec")
        assertEquals(a.news, b.news)
    }

    @Test fun lazadaBlocksWithoutDeliveryPage() {
        assertTrue(block("Seller to Pack", "Get by 30 Dec-02 Jan").noPage)
        assertTrue(block("Seller to Pack", "Get by 05 Jan").noPage)
        val s = block("In Transit", "Seller handles the delivery for your order. Contact seller for more delivery details.")
        assertTrue(s.noPage && s.seller)
        assertTrue(block("To ship", null).noPage)
    }

    @Test fun lazadaFinishedBlocks() {
        assertTrue(block("Delivered", "27 Dec-27 Dec Package delivered!").delivered)
        assertTrue(block("Cancelled", null).cancelled)
        assertFalse(block("Cancelled", null).delivered)
        // "Refund completed" on one product does not cancel the whole order.
        assertFalse(block("In Transit", "27 Dec-27 Dec Departed", "Refund completed").cancelled)
    }

    @Test fun missedSyncIsMadeUpOnTheCharger() {
        assertTrue(CardText.catchUp(missed = true, charging = true, battery = 19, hour = 14))
        assertTrue(CardText.catchUp(missed = true, charging = false, battery = 30, hour = 14))
        assertFalse(CardText.catchUp(missed = true, charging = false, battery = 29, hour = 14))
        assertFalse(CardText.catchUp(missed = false, charging = true, battery = 80, hour = 14))
        // The tablet stays dark in the evening and at night.
        assertFalse(CardText.catchUp(missed = true, charging = true, battery = 80, hour = 19))
        assertFalse(CardText.catchUp(missed = true, charging = true, battery = 80, hour = 6))
    }

    @Test fun twoOrdersInOneParcel() {
        // Lazada, 27 Dec 2026: lamp and cable of two sellers travel in parcel TH65019GX2703H0.
        val lamp = "1144424107096610"
        val cable = "1144415573096610"
        // Only the lamp is known for the parcel: the cable's page must not be taken for the lamp.
        assertNull(CardText.orderFor(listOf(lamp), listOf(cable)))
        assertNull(CardText.orderFor(listOf(lamp), emptyList()))
        // Both are known: each card finds its own order.
        assertEquals(cable, CardText.orderFor(listOf(lamp, cable), listOf(cable)))
        assertEquals(lamp, CardText.orderFor(listOf(lamp, cable), listOf(lamp)))
        // The same product ordered twice, each in its own parcel.
        assertEquals("2", CardText.orderFor(listOf("2"), listOf("1", "2")))
        // Twice in one parcel: the order page has to tell.
        assertNull(CardText.orderFor(listOf("1", "2"), listOf("1", "2")))
    }

    @Test fun moreThanOneItem() {
        val c = card("LESTPRO | To Receive | Round Head Nut | M2.5x6x6 (10 units) | x4 | ฿10 | View More | Total 5 items | : | ฿52 | Expected delivery: 27 Dec | Parcel has arrived at the sorting center")!!
        assertEquals("LESTPRO | To Receive | Round Head Nut | M2.5x6x6 (10 units) | x4 | ฿10 | Total 5 items | : | ฿52", c.identity)
    }

    @Test fun orderNumberOfAShopeePage() {
        val wanted = setOf("2612283FPRFD4C", "2612283PJC5K6M")
        // Several products push the number below the first screen: there is none to find yet.
        assertNull(CardText.orderNumber("Order Details\nSPX Express\n:\nTH261651115973K\nM3x10 (5 units)\nx1\nReturn/Refund\nOrder Received", wanted))
        assertEquals("2612283FPRFD4C", CardText.orderNumber("Order Total:\n฿53\nOrder ID\n2612283FPRFD4C\nCOPY", emptySet()))
        // All texts of a page with three products as the tablet holds them, 2026-12-30; the last lines are below the screen.
        val page = "Order Details\nEstimated delivery date: 30 Dec - 31 Dec\nShipping Information\nSPX Express\n:\nTH2629293777932\n30-12-2026 12:45\n" +
            "CK MY SHOP\nTEMFLEX 150 black\nx1\n฿16\nOrder Total:\n฿52\nSupport Center\nOrder actions\nRequest for Return/Refund\nContact Seller\n" +
            "Order ID\n2612283PJC5K6M\nCopy\nPaid by\nCredit / Debit Card\nOrder Time\n28-12-2026 10:21"
        assertEquals("2612283PJC5K6M", CardText.orderNumber(page, emptySet()))
        // Without its label only a number that Home Assistant waits for counts.
        assertEquals("2612283PJC5K6M", CardText.orderNumber("Order Total:\n฿52\n2612283PJC5K6M\nCopy", wanted))
        assertNull(CardText.orderNumber("Order Total:\n฿52\n2612289ZZZZZZZ\nCopy", wanted))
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

    @Test fun sameOrderFromToShipToDelivered() {
        fun c(status: String, tab: String) = CardText.shopee(listOf("Shop", status, "Wood screws 4x40", "x1", "฿99", "Total 1 item:", "฿99"), tab)!!
        assertEquals(c("To Ship", "To Ship").identity, c("To Receive", "To Receive").identity)
        assertEquals(c("Delivered", "To Receive").identity, c("To Receive", "To Receive").identity)
    }

    @Test fun refundedOrderIsNotDelivered() {
        val c = CardText.shopee(listOf("Shop", "Completed", "Returned toy car", "x1", "฿99", "Total 1 item:", "฿99", "Refunded"), "Completed")!!
        assertTrue(c.refunded); assertFalse(c.delivered)
        val open = CardText.shopee(listOf("Shop", "To Receive", "Returned toy car completed", "x1", "฿99", "Total 1 item:", "฿99"), "To Receive")!!
        assertFalse(open.refunded)
    }

    @Test fun twoOrdersWithTheSameText() {
        assertEquals(listOf(0, 1), CardText.sameTextOrders(listOf(100 to 400, 420 to 720)))
        assertEquals(listOf(1, 0), CardText.sameTextOrders(listOf(420 to 720, 100 to 400)))
        // Shop row and product row of one card.
        assertEquals(listOf(0, 0), CardText.sameTextOrders(listOf(100 to 400, 100 to 400)))
        assertEquals(listOf(0, 0, 1), CardText.sameTextOrders(listOf(100 to 400, 150 to 300, 400 to 700)))
    }

    @Test fun orderedAgain() {
        val card = setOf("wood", "screws", "4x40", "box", "shopx", "100")
        assertTrue(CardText.sameProduct(setOf("wood", "screws", "4x40"), card))
        assertFalse(CardText.sameProduct(setOf("wood", "glue", "bottle", "box"), card))
        assertFalse(CardText.sameProduct(setOf("box"), card))
    }

    @Test fun orderNumberNeedsADigit() {
        assertEquals(null, CardText.orderNumber("Order ID\nCONFIRMATIONSENT", emptySet()))
        assertEquals("2612283FPRFD4C", CardText.orderNumber("Order ID #2612283fprfd4c", emptySet()))
    }

    @Test fun buttonsThatMustNotBePressed() {
        for (s in listOf("Order Received", "Order Received - Confirm that you got it", "Confirm that you have received the order",
            "btn_order_received", "btn_confirm", "Pay Now", "Buy Again", "Cancel Order", "Return/Refund", "ยืนยันการรับสินค้า")) {
            assertTrue(s, CardText.isAction(s)); assertTrue(s, CardText.isDangerous(s))
        }
        // Products and events that only contain such words can still be opened.
        for (s in listOf("Noise Cancelling Earbuds", "Remote control with copy function", "Returnable spring for doors", "View Order", "To Receive",
            "30 Dec-2 Jan Your package has been handed over", "Payment terminal holder", "Paper roll")) assertFalse(s, CardText.isAction(s))
    }

    @Test fun linkCheckBeforeEveryHourlySync() {
        fun next(s: String) = CardText.nextLinkCheck(java.time.ZonedDateTime.parse(s)).toString().take(16)
        assertEquals("2026-12-31T18:03", next("2026-12-31T17:20:00+07:00"))
        assertEquals("2026-12-31T08:03", next("2026-12-31T07:03:00+07:00"))
        assertEquals("2027-01-01T07:03", next("2026-12-31T18:03:00+07:00"))
        assertEquals("2026-12-31T07:03", next("2026-12-31T02:00:00+07:00"))
    }

    @Test fun aPageReadBeforeCountsOnlyForItsOwnOrder() {
        val none = emptySet<String>()
        // The only order of this product.
        assertTrue(CardText.trustCache("A", listOf("A"), setOf("A"), none))
        // Two open orders with different texts: each keeps what was read, nothing is opened again.
        assertTrue(CardText.trustCache("A", listOf("A", "B"), setOf("A", "B"), none))
        assertTrue(CardText.trustCache("B", listOf("A", "B"), setOf("A", "B"), setOf("A")))
        // Same text twice in one sync: the second card is the other order.
        assertFalse(CardText.trustCache("A", listOf("A", "B"), setOf("A", "B"), setOf("A")))
        // A is closed, so a card that still looks like it is B.
        assertFalse(CardText.trustCache("A", listOf("A", "B"), setOf("B"), none))
        // Neither is asked for: nothing to find out.
        assertTrue(CardText.trustCache("A", listOf("A", "B"), none, none))
    }

    @Test fun productsThatStartLikeAButton() {
        for (s in listOf("ชำระล้างคราบสกปรก น้ำยาทำความสะอาด", "Extend 3m power cable")) assertFalse(s, CardText.isAction(s))
        for (s in listOf("ชำระเงิน", "Extend confirmation", "Extend")) assertTrue(s, CardText.isAction(s))
    }
}
