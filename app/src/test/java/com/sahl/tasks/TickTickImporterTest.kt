package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class TickTickImporterTest {

    @Test fun importsSimpleRepeatRulesAndPreservesFiniteLimits() {
        assertEquals("DAILY:1", TickTickImporter.parseRepeat("RRULE:FREQ=DAILY"))
        assertEquals("WEEKLY:2:MON,WED", TickTickImporter.parseRepeat("RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE"))
        assertEquals("MONTHLY:3", TickTickImporter.parseRepeat("RRULE:FREQ=MONTHLY;INTERVAL=3"))
        assertEquals("YEARLY:1", TickTickImporter.parseRepeat("RRULE:FREQ=YEARLY"))
        assertTrue(TickTickImporter.parseRepeat("RRULE:FREQ=DAILY;COUNT=4").contains("COUNT=4"))
        val csv = "List Name,Title,Repeat\nInbox,Example,\"RRULE:FREQ=WEEKLY;BYDAY=MO,WE\""
        assertEquals("WEEKLY:1:MON,WED", TickTickImporter.import(csv, emptyList()).tasks.single().recurrenceRule)
    }

    @Test fun normalizesMonthlyVariantsCompletionRulesAndLegacyExports() {
        val cases = mapOf(
            "RRULE:FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=24" to "2027-02-24",
            "RRULE:FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=-1" to "2027-02-28",
            "RRULE:FREQ=MONTHLY;INTERVAL=1;TT_SKIP=WEEKEND" to "2027-02-24",
            "TRIGGER:FREQ=MONTHLY;INTERVAL=1" to "2027-03-01",
            "FREQ=MONTHLY" to "2027-02-24",
            "ERULE:CYCLE=MONTH;INTERVAL=1" to "2027-02-24",
            "Monthly" to "2027-02-24",
        )
        val due = LocalDate.parse("2027-01-24").toEpochDay()
        val completed = LocalDate.parse("2027-02-01").toEpochDay()
        cases.forEach { (raw, expected) ->
            val rule = TickTickImporter.parseRepeat(raw)
            assertTrue(raw, rule.isNotEmpty())
            assertEquals(raw, LocalDate.parse(expected).toEpochDay(),
                RecurrenceEngine.next(rule, if (raw.contains("BYMONTHDAY=-1")) due + 7 else due, null, completed)?.nextDueEpochDay)
        }
        assertEquals("AFTER_COMPLETE:3D", TickTickImporter.parseRepeat("TRIGGER:FREQ=DAILY;INTERVAL=3"))
        assertEquals("MONTHLY:2", TickTickImporter.parseRepeat(" \" rrule:freq=monthly ; interval=2;WKST=SU;TT_OTHER=1 \" "))
        for ((cycle, freq) in mapOf("DAY" to "DAILY", "WEEK" to "WEEKLY", "YEAR" to "YEARLY")) {
            assertEquals("$freq:1", TickTickImporter.parseRepeat("ERULE:CYCLE=$cycle"))
        }
        for (invalid in listOf("FREQ=MONTHLY;INTERVAL=0", "FREQ=MONTHLY;BYMONTHDAY=0",
            "FREQ=MONTHLY;BYDAY=6MO", "FREQ=DAILY;COUNT=0", "FREQ=MONTHLY;UNTIL=bad")) {
            assertEquals(invalid, "", TickTickImporter.parseRepeat(invalid))
        }
    }

    @Test fun headerDetectionAndQuotedRepeatAreCaseInsensitiveAndTrimmed() {
        val csv = " list name , title , rEpEaT \nInbox,Example,\"  rrule:freq=monthly;interval=1;bymonthday=24  \""
        val task = TickTickImporter.import(csv, emptyList()).tasks.single()
        assertTrue(task.recurrenceRule.contains("BYMONTHDAY=24"))
    }

    private val sampleTickTickCsv = buildString {
        appendLine("\"Date: 2026-12-01+0000\"")
        appendLine("\"Version: 7.1\"")
        appendLine("\"Status: ")
        appendLine("0 Normal")
        appendLine("1 Completed")
        appendLine("2 Archived\"")
        appendLine("\"Folder Name\",\"List Name\",\"Title\",\"Kind\",\"Tags\",\"Content\",\"Is Check list\",\"Start Date\",\"Due Date\",\"Reminder\",\"Repeat\",\"Priority\",\"Status\",\"Created Time\",\"Completed Time\",\"Order\",\"Timezone\",\"Is All Day\",\"Is Floating\",\"Column Name\",\"Column Order\",\"View Mode\",\"taskId\",\"parentId\"")
        appendLine("\"\",\"Inbox\",\"Buy groceries\",\"CHECKLIST\",\"errands, home\",\"Remember \"\"fresh\"\" produce")
        appendLine("▫Milk")
        appendLine("▪Whole wheat bread")
        appendLine("- [ ] Olive oil")
        appendLine("- [x] Honey\",\"Y\",\"\",\"2026-12-10T09:30:00+0000\",\"\",\"\",\"5\",\"0\",\"2026-12-01T08:00:00+0000\",\"\",\"100\",\"UTC\",\"false\",\"false\",\"\",\"\",\"list\",\"tt-100\",\"\"")
        appendLine("\"\",\"Work\",\"Quarterly review\",\"TEXT\",\"q4\",\"Line 1")
        appendLine("Line 2 with \"\"quotes\"\"\",\"N\",\"\",\"2026-12-15T00:00:00+0000\",\"\",\"\",\"3\",\"0\",\"2026-12-01T09:00:00+0000\",\"\",\"200\",\"UTC\",\"true\",\"false\",\"\",\"\",\"list\",\"tt-200\",\"\"")
        appendLine("\"\",\"Work\",\"Prepare slides\",\"TEXT\",\"\",\"\",\"N\",\"\",\"\",\"\",\"\",\"1\",\"0\",\"2026-12-01T09:05:00+0000\",\"\",\"1\",\"UTC\",\"true\",\"false\",\"\",\"\",\"list\",\"tt-201\",\"tt-200\"")
        appendLine("\"\",\"Work\",\"Send summary\",\"TEXT\",\"\",\"\",\"N\",\"\",\"\",\"\",\"\",\"0\",\"2\",\"2026-12-01T09:10:00+0000\",\"2026-12-02T10:00:00+0000\",\"2\",\"UTC\",\"true\",\"false\",\"\",\"\",\"list\",\"tt-202\",\"tt-200\"")
        appendLine("\"\",\"شخصي\",\"قراءة سورة الكهف\",\"TEXT\",\"جمعة\",\"بعد الفجر\",\"N\",\"\",\"2026-12-04T06:00:00+0000\",\"\",\"\",\"1\",\"2\",\"2026-12-01T07:00:00+0000\",\"2026-12-04T07:00:00+0000\",\"300\",\"UTC\",\"false\",\"false\",\"\",\"\",\"list\",\"tt-300\",\"\"")
    }

    @Test
    fun importsRealTickTickCsvWithPreambleChecklistsSubtasksAndArabic() {
        val res = TickTickImporter.import(sampleTickTickCsv, existingLists = emptyList(), now = 1000L, zone = ZoneOffset.UTC)

        // Two custom lists created: "Work" and "شخصي" (Inbox maps to null)
        assertEquals(2, res.newLists.size)
        assertEquals(setOf("Work", "شخصي"), res.newLists.map { it.name }.toSet())

        // 3 top-level tasks (tt-201 and tt-202 are subtasks of tt-200 -> checklist items)
        assertEquals(3, res.tasks.size)

        val groceries = res.tasks.first { it.title == "Buy groceries" }
        assertNull(groceries.listId)
        assertEquals(3, groceries.priority) // TickTick 5 -> 3 (High)
        assertFalse(groceries.isCompleted)
        assertEquals("Remember \"fresh\" produce", groceries.notes)
        assertEquals(listOf("errands", "home"), groceries.tags)
        assertEquals(LocalDate.of(2026, 12, 10).toEpochDay(), groceries.dueDateEpochDay)
        assertEquals(9 * 60 + 30, groceries.dueTimeMin)

        val groceryItems = res.checklistItems.filter { it.taskId == groceries.id }.sortedBy { it.sortOrder }
        assertEquals(4, groceryItems.size)
        assertEquals(listOf("Milk" to false, "Whole wheat bread" to true, "Olive oil" to false, "Honey" to true),
            groceryItems.map { it.text to it.isDone })

        val review = res.tasks.first { it.title == "Quarterly review" }
        assertEquals(2, review.priority) // TickTick 3 -> 2 (Medium)
        assertEquals("Line 1\nLine 2 with \"quotes\"", review.notes)
        assertEquals(LocalDate.of(2026, 12, 15).toEpochDay(), review.dueDateEpochDay)
        assertNull(review.dueTimeMin) // Is All Day = true

        val reviewSubs = res.checklistItems.filter { it.taskId == review.id }.sortedBy { it.sortOrder }
        assertEquals(2, reviewSubs.size)
        assertEquals("Prepare slides", reviewSubs[0].text)
        assertFalse(reviewSubs[0].isDone)
        assertEquals("Send summary", reviewSubs[1].text)
        assertTrue(reviewSubs[1].isDone) // Status 2 -> done

        val arabic = res.tasks.first { it.title == "قراءة سورة الكهف" }
        assertEquals(1, arabic.priority) // TickTick 1 -> 1 (Low)
        assertTrue(arabic.isCompleted) // Status 2 -> completed
        assertEquals(res.newLists.first { it.name == "شخصي" }.id, arabic.listId)
    }

    @Test
    fun normalizesQuotedCrOnlyContentAndPreservesChecklistStates() {
        val content = "▫مراية\r▪Book flights\r▫خط eSim"
        val csv = "List Name,Title,Content,taskId\r\nInbox,Travel,\"$content\",travel\r"
        assertEquals("▫مراية\n▪Book flights\n▫خط eSim", TickTickImporter.parseCsv(csv)[1][2])

        val result = TickTickImporter.import(csv, emptyList())
        assertEquals("", result.tasks.single().notes)
        assertEquals(listOf("مراية" to false, "Book flights" to true, "خط eSim" to false),
            result.checklistItems.map { it.text to it.isDone })
    }

    @Test
    fun importsInlineMarkersWithAndWithoutALeadingMarker() {
        val csv = """
            List Name,Title,Content,taskId
            Inbox,Kitchen,"طبخ للأطباق ▪ مراية ▪ خاتم هبة ▫ Drill",kitchen
            Inbox,Travel,"▫ Travel plans ▪ الرحلة نفسها 3600 ▫ ▪ خط eSim",travel
        """.trimIndent()
        val result = TickTickImporter.import(csv, emptyList())
        assertTrue(result.tasks.all { it.notes.isEmpty() })
        assertEquals(listOf(
            "طبخ للأطباق" to false, "مراية" to true, "خاتم هبة" to true, "Drill" to false,
            "Travel plans" to false, "الرحلة نفسها 3600" to true, "خط eSim" to true,
        ), result.checklistItems.map { it.text to it.isDone })
        assertEquals(listOf(0L, 1L, 2L, 3L, 0L, 1L, 2L), result.checklistItems.map { it.sortOrder })
    }

    @Test
    fun preservesProseAroundChecklistLinesWithMixedSeparators() {
        val content = "Before\r\n▫الحجز ▪ Pay\u2028Between\r- [x] Pack ▫ Call\n▪Done\u2029بعد"
        val (notes, items) = TickTickImporter.splitContent(content)
        assertEquals("Before\nBetween\nبعد", notes)
        assertEquals(listOf("الحجز" to false, "Pay" to true, "Pack" to true, "Call" to false, "Done" to true),
            items.map { it.text to it.done })
    }

    @Test
    fun reimportKeepsTheIdsUsedByTheUpgradeForExistingChecklistRows() {
        val header = "List Name,Title,Content,taskId\n"
        val legacyIds = TickTickImporter.import(
            header + "Inbox,Travel,\"▫Before\n▪الرحلة\n▫After\",travel", emptyList(),
        ).checklistItems.map { it.id }
        val result = TickTickImporter.import(
            header + "Inbox,Travel,\"▫Before\n▪الرحلة\r▫خط eSim ▪ Pack\n▫After\",travel", emptyList(),
        )
        val collapsedId = legacyIds[1]
        assertEquals(listOf(legacyIds[0], collapsedId, Ids.checklistRepairChild(collapsedId, 1),
            Ids.checklistRepairChild(collapsedId, 2), legacyIds[2]),
            result.checklistItems.map { it.id })
        assertEquals(listOf("Before" to false, "الرحلة" to true, "خط eSim" to false,
            "Pack" to true, "After" to false), result.checklistItems.map { it.text to it.isDone })
    }

    @Test
    fun reusesExistingListsCaseInsensitivelyAndProducesStableIds() {
        val existing = listOf(TaskList("existing-work", "work"))
        val r1 = TickTickImporter.import(sampleTickTickCsv, existingLists = existing, now = 1000L, zone = ZoneOffset.UTC)
        val r2 = TickTickImporter.import(sampleTickTickCsv, existingLists = existing, now = 2000L, zone = ZoneOffset.UTC)

        // Only "شخصي" should be newly created; "Work" reuses existing-work
        assertEquals(1, r1.newLists.size)
        assertEquals("existing-work", r1.tasks.first { it.title == "Quarterly review" }.listId)
        assertEquals(r1.tasks.map { it.id }, r2.tasks.map { it.id })
        assertEquals(r1.checklistItems.map { it.id }, r2.checklistItems.map { it.id })
    }

    @Test(expected = TickTickImporter.ImportException::class)
    fun rejectsCsvWithoutTickTickHeader() {
        TickTickImporter.import("colA,colB\n1,2\n", emptyList())
    }

    @Test
    fun treatsWontDoStatusAsCompleted() {
        assertTrue(TickTickImporter.isCompletedStatus("1"))
        assertTrue(TickTickImporter.isCompletedStatus("2"))
        assertTrue(TickTickImporter.isCompletedStatus("-1"))
        assertFalse(TickTickImporter.isCompletedStatus("0"))
    }
}
