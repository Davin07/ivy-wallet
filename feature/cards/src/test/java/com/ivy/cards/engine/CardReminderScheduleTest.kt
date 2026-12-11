package com.ivy.cards.engine

import io.kotest.matchers.shouldBe
import java.time.LocalDate
import org.junit.Test

class CardReminderScheduleTest {

    @Test
    fun `cutoff day matches the statement day`() {
        CardReminderSchedule.isCutoffDay(LocalDate.of(2025, 12, 5), 5) shouldBe true
        CardReminderSchedule.isCutoffDay(LocalDate.of(2025, 12, 6), 5) shouldBe false
    }

    @Test
    fun `statement day is clamped so it always exists in the month`() {
        CardReminderSchedule.isCutoffDay(LocalDate.of(2025, 2, 28), 31) shouldBe true
        CardReminderSchedule.isCutoffDay(LocalDate.of(2025, 3, 30), 31) shouldBe false
    }

    @Test
    fun `zero days left on the cutoff day itself`() {
        CardReminderSchedule.daysUntilCutoff(LocalDate.of(2025, 12, 5), 5) shouldBe 0
    }

    @Test
    fun `counts the days of the current cycle`() {
        CardReminderSchedule.daysUntilCutoff(LocalDate.of(2025, 12, 1), 5) shouldBe 4
        CardReminderSchedule.daysUntilCutoff(LocalDate.of(2025, 12, 4), 5) shouldBe 1
    }

    @Test
    fun `rolls over to the next month`() {
        CardReminderSchedule.daysUntilCutoff(LocalDate.of(2025, 11, 28), 5) shouldBe 7
    }
}
