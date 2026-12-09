package com.sahl.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.chrono.HijrahDate

class RecurrenceEngineTest {
    private fun day(date: String) = LocalDate.parse(date).toEpochDay()

    @Test fun realExportRulesAdvanceAndCloneChecklistsForEveryPrefix() {
        val fixtures = listOf(
            Triple("FREQ=MONTHLY;INTERVAL=1", "2027-01-31", "2027-02-28"),
            Triple("FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=24", "2027-01-24", "2027-02-24"),
            Triple("FREQ=MONTHLY;INTERVAL=5;BYMONTHDAY=16", "2027-01-16", "2027-06-16"),
            Triple("FREQ=MONTHLY;INTERVAL=6;BYMONTHDAY=30", "2027-08-30", "2028-02-29"),
            Triple("FREQ=MONTHLY;INTERVAL=6;BYMONTHDAY=30", "2026-08-30", "2027-02-28"),
            Triple("FREQ=MONTHLY;INTERVAL=1;BYDAY=1FR", "2027-01-01", "2027-02-05"),
            Triple("FREQ=MONTHLY;INTERVAL=1;BYDAY=2MO", "2027-01-11", "2027-02-08"),
            Triple("FREQ=MONTHLY;INTERVAL=1;BYDAY=-1FR", "2027-01-29", "2027-02-26"),
            Triple("FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=18;TT_SKIP=WEEKEND", "2027-01-18", "2027-04-18"),
            Triple("FREQ=WEEKLY;WKST=SU;INTERVAL=1;BYDAY=FR", "2027-01-01", "2027-01-08"),
            Triple("FREQ=WEEKLY;WKST=SU;INTERVAL=4;BYDAY=SA", "2027-01-02", "2027-01-30"),
            Triple("FREQ=DAILY;INTERVAL=30", "2027-01-01", "2027-01-31"),
            Triple("FREQ=YEARLY;INTERVAL=1;BYMONTH=5;BYMONTHDAY=29", "2027-01-01", "2027-05-29"),
            Triple("FREQ=YEARLY;INTERVAL=1;BYMONTH=5;BYMONTHDAY=29", "2027-05-29", "2028-05-29"),
            Triple("FREQ=YEARLY;INTERVAL=1", "2027-05-29", "2028-05-29"),
        )
        for (prefix in listOf("", "RRULE:", "TRIGGER:")) for ((raw, start, expected) in fixtures) {
            val rule = TickTickImporter.parseRepeat(prefix + raw)
            org.junit.Assert.assertTrue(prefix + raw, rule.isNotBlank())
            val task = Task("source", "work", "Review", dueDateEpochDay = day(start), recurrenceRule = rule)
            val successor = requireNotNull(RecurrenceEngine.successor(task,
                listOf(ChecklistItem("item", task.id, "Check", true)), day(start), 100))
            assertEquals(prefix + raw, day(expected), successor.task.dueDateEpochDay)
            assertEquals("work", successor.task.listId)
            assertFalse(successor.items.single().isDone)
            assertEquals(successor.task.id, successor.items.single().taskId)
            assertNotEquals("item", successor.items.single().id)
        }
        for (prefix in listOf("", "RRULE:", "TRIGGER:")) {
            val rule = TickTickImporter.parseRepeat(prefix + "FREQ=DAILY;COUNT=1;INTERVAL=1")
            org.junit.Assert.assertTrue(rule.isNotBlank())
            assertNull(RecurrenceEngine.next(rule, day("2027-01-01"), null, day("2027-01-01")))
        }
    }

    @Test fun importedMonthlyRulesPreserveListAndMonthEndAcrossCompletions() {
        for ((raw, start, feb, march) in listOf(
            listOf("FREQ=MONTHLY;BYMONTHDAY=24", "2027-01-24", "2027-02-24", "2027-03-24"),
            listOf("FREQ=MONTHLY;BYMONTHDAY=31", "2027-01-31", "2027-02-28", "2027-03-31"),
            listOf("FREQ=MONTHLY;BYMONTHDAY=31", "2028-01-31", "2028-02-29", "2028-03-31"),
            listOf("FREQ=MONTHLY;BYMONTHDAY=-1", "2027-01-31", "2027-02-28", "2027-03-31"),
            listOf("FREQ=MONTHLY;COUNT=3", "2028-01-31", "2028-02-29", "2028-03-31"),
        )) {
            val task = Task("monthly", "work", "Review", dueDateEpochDay = day(start), dueTimeMin = 540,
                recurrenceRule = TickTickImporter.parseRepeat(raw))
            val next = requireNotNull(RecurrenceEngine.successor(task, emptyList(), day(start), 1)).task
            assertEquals("work", next.listId)
            assertEquals(day(feb), next.dueDateEpochDay)
            assertEquals(540, next.dueTimeMin)
            val third = requireNotNull(RecurrenceEngine.successor(next, emptyList(), day(feb), 2)).task
            assertEquals("work", third.listId)
            assertEquals(day(march), third.dueDateEpochDay)
            if (raw.contains("COUNT")) assertNull(RecurrenceEngine.successor(third, emptyList(), day(march), 3))
        }
    }

    @Test fun importedMonthlyWeekdaysIntervalsAndUntilAreHonored() {
        fun next(raw: String, due: String) = RecurrenceEngine.next(TickTickImporter.parseRepeat(raw), day(due), null, day(due))?.nextDueEpochDay
        assertEquals(day("2027-02-01"), next("FREQ=MONTHLY;BYDAY=1MO", "2027-01-04"))
        assertEquals(day("2027-01-26"), next("FREQ=MONTHLY;BYDAY=TU,FR", "2027-01-22"))
        assertEquals(day("2027-02-26"), next("FREQ=MONTHLY;BYDAY=-1FR", "2027-01-29"))
        assertEquals(day("2027-03-24"), next("FREQ=MONTHLY;INTERVAL=2;BYMONTHDAY=24", "2027-01-24"))
        assertEquals(day("2027-02-24"), next("FREQ=MONTHLY;BYMONTHDAY=24;UNTIL=20270224T235959Z", "2027-01-24"))
        assertNull(next("FREQ=MONTHLY;BYMONTHDAY=24;UNTIL=20270223", "2027-01-24"))
        assertNull(next("FREQ=MONTHLY;COUNT=1", "2027-01-24"))
    }

    @Test fun missingDueDateUsesCompletionDayAndPreservesMonthlyAnchor() {
        val today = day("2028-01-31")
        val successor = requireNotNull(RecurrenceEngine.successor(
            Task("id", null, "Task", recurrenceRule = "MONTHLY:1"), emptyList(), today, 1L))
        assertEquals(day("2028-02-29"), successor.task.dueDateEpochDay)
        assertEquals("MONTHLY:1:31", successor.task.recurrenceRule)
    }

    @Test fun dailyPreservesDueTimeAndSupportsIntervals() {
        assertEquals(RecurrenceEngine.Occurrence(day("2026-12-09"), 540),
            RecurrenceEngine.next("DAILY:1", day("2026-12-08"), 540, day("2026-12-08")))
        assertEquals(RecurrenceEngine.Occurrence(day("2026-12-11"), null),
            RecurrenceEngine.next("DAILY:3", day("2026-12-08"), null, day("2026-12-10")))
        assertNull(RecurrenceEngine.next("DAILY:0", day("2026-12-08"), null, day("2026-12-08")))
    }

    @Test fun weeklyUsesSelectedWeekdaysAndWeekInterval() {
        val monday = day("2026-12-07")
        val wednesday = day("2026-12-09")
        assertEquals(wednesday, RecurrenceEngine.next("WEEKLY:2:MON,WED", monday, null, monday)?.nextDueEpochDay)
        assertEquals(day("2026-12-21"), RecurrenceEngine.next("WEEKLY:2:MON,WED", wednesday, null, wednesday)?.nextDueEpochDay)
    }

    @Test fun january31ReturnsToMarch31AfterShortMonths() {
        for ((year, feb) in listOf(2027 to 28, 2028 to 29)) {
            val jan = day("$year-01-31")
            val rule = RecurrenceEngine.anchoredRule("MONTHLY:1", jan)
            val next = requireNotNull(RecurrenceEngine.next(rule, jan, null, jan))
            assertEquals(day("$year-02-$feb"), next.nextDueEpochDay)
            assertEquals(day("$year-03-31"),
                RecurrenceEngine.next(rule, next.nextDueEpochDay, null, next.nextDueEpochDay)?.nextDueEpochDay)
        }
    }

    @Test fun yearlyClampsLeapDayAndRecoversIt() {
        var due = day("2024-02-29")
        val rule = RecurrenceEngine.anchoredRule("YEARLY:1", due)
        for (year in 2025..2028) {
            due = requireNotNull(RecurrenceEngine.next(rule, due, 30, due)).nextDueEpochDay
            assertEquals(day("$year-02-" + if (year == 2028) "29" else "28"), due)
        }
    }

    @Test fun hijriUsesCalendarMonthsAndYears() {
        val ramadan = HijrahDate.of(1448, 9, 1).toEpochDay()
        assertEquals(HijrahDate.of(1448, 10, 1).toEpochDay(),
            RecurrenceEngine.next("HIJRI_MONTHLY:1", ramadan, null, ramadan)?.nextDueEpochDay)
        assertEquals(HijrahDate.of(1449, 9, 1).toEpochDay(),
            RecurrenceEngine.next("HIJRI_YEARLY:1", ramadan, null, ramadan)?.nextDueEpochDay)
    }

    @Test fun hijriWhiteDaysRepeatWithinTheMonthBeforeAdvancing() {
        val days = listOf(HijrahDate.of(1448, 9, 13), HijrahDate.of(1448, 9, 14),
            HijrahDate.of(1448, 9, 15), HijrahDate.of(1448, 10, 13)).map { it.toEpochDay() }
        days.zipWithNext().forEach { (current, next) ->
            assertEquals(next, RecurrenceEngine.next("HIJRI_MONTHLY:1:13,14,15", current, null, current)?.nextDueEpochDay)
        }
    }

    @Test fun afterCompletionUsesActualDateAndSupportsAllUnits() {
        val completed = day("2026-12-31")
        for ((rule, expected) in listOf("3D" to "2027-01-03", "1W" to "2027-01-07", "2M" to "2027-02-28")) {
            assertEquals(day(expected),
                RecurrenceEngine.next("AFTER_COMPLETE:$rule", day("2026-12-20"), null, completed)?.nextDueEpochDay)
        }
    }

    @Test fun successorReusesChecklistTextButResetsItsStateAndUsesStableIds() {
        val today = day("2026-12-08")
        val task = Task("old", "list", "Title", notes = "notes", priority = 3, tagsCsv = "tag",
            dueDateEpochDay = today, dueTimeMin = 480, reminderOffsetMin = 30, recurrenceRule = "DAILY:1",
            prayerAnchor = "FAJR:+15")
        val items = listOf(ChecklistItem("item", task.id, "Reusable", true, 2L), ChecklistItem("deleted", task.id, "Deleted", deletedAt = 1))
        val next = requireNotNull(RecurrenceEngine.successor(task, items, today, 100L))
        assertEquals(task.copy(id = next.task.id, dueDateEpochDay = today + 1, createdAt = 100, updatedAt = 100), next.task)
        assertNotEquals(task.id, next.task.id)
        val item = next.items.single()
        assertEquals(next.task.id, item.taskId)
        assertEquals("Reusable", item.text)
        assertFalse(item.isDone)
        assertNotEquals("item", item.id)
        val retry = requireNotNull(RecurrenceEngine.successor(task, items, today + 1, 101L))
        assertEquals(next.task.id, retry.task.id)
        assertEquals(item.id, retry.items.single().id)
    }
}
