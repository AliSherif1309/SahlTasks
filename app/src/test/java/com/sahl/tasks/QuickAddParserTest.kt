package com.sahl.tasks

import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAddParserTest {
    private val now = LocalDateTime.of(2026, 12, 9, 12, 0)
    private val today = now.toLocalDate()

    @Test fun relativeDatesAndTimesInEnglishAndArabic() {
        val tomorrow = today.plusDays(1)
        for (input in listOf("Pay internet tomorrow 6pm", "Pay internet tomorrow at 6:00 pm", "Pay internet tomorrow 18:00")) {
            assertEquals(QuickAddParser.Result("Pay internet", tomorrow, LocalTime.of(18, 0)), QuickAddParser.parse(input, now))
        }
        for (date in listOf("بكرة", "غدا", "غداً", "غدًا")) {
            assertEquals(QuickAddParser.Result("مراجعة التقرير", tomorrow, LocalTime.of(18, 0)),
                QuickAddParser.parse("مراجعة التقرير $date ٦م", now))
        }
        for (date in listOf("today", "اليوم", "النهاردة")) {
            assertEquals(QuickAddParser.Result("Report", today, LocalTime.of(9, 0)),
                QuickAddParser.parse("Report $date 9 صباحا", now))
        }
        assertEquals(QuickAddParser.Result("اتصل", tomorrow, LocalTime.of(18, 30)),
            QuickAddParser.parse("اتصل بكرة الساعة ٦:٣٠ مساء", now))
        assertEquals(QuickAddParser.Result("عمل", today, LocalTime.of(9, 0)), QuickAddParser.parse("عمل اليوم 9ص", now))
    }

    @Test fun understandsEachWeekdayInBothLanguages() {
        val english = listOf("wednesday", "thursday", "friday", "saturday", "sunday", "monday", "tuesday")
        val arabic = listOf("الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد", "الاثنين", "الثلاثاء")
        for (days in listOf(english, arabic)) {
            days.forEachIndexed { offset, day ->
                assertEquals(QuickAddParser.Result("Task name", today.plusDays(offset.toLong()), null),
                    QuickAddParser.parse("Task $day name", now))
            }
        }
        assertEquals(today.plusDays(2), QuickAddParser.parse("الجمعة", now).dueDate)
    }

    @Test fun timeOnlyAndUnmatchedText() {
        assertEquals(QuickAddParser.Result("Call", today.plusDays(1), LocalTime.MIDNIGHT), QuickAddParser.parse("Call 12am", now))
        assertEquals(QuickAddParser.Result("Call", today, LocalTime.of(18, 30)), QuickAddParser.parse("Call 6:30 PM", now))
        for (input in listOf("review Tomorrowland", "memo 99:99", "مراجعة اليوميات", "Order 42")) {
            assertEquals(QuickAddParser.Result(input, null, null), QuickAddParser.parse(input, now))
        }
    }
}
