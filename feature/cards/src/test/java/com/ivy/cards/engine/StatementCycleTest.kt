package com.ivy.cards.engine

import io.kotest.matchers.shouldBe
import org.junit.Test
import java.time.LocalDate

class StatementCycleTest {

    @Test
    fun `period containing a date after the cut-off starts this month`() {
        val window = StatementCycle.windowContaining(LocalDate.of(2026, 12, 7), statementDay = 5)

        window.start shouldBe LocalDate.of(2026, 12, 5)
        window.endExclusive shouldBe LocalDate.of(2027, 1, 5)
    }

    @Test
    fun `period containing a date before the cut-off started last month`() {
        val window = StatementCycle.windowContaining(LocalDate.of(2026, 12, 3), statementDay = 5)

        window.start shouldBe LocalDate.of(2026, 11, 5)
        window.endExclusive shouldBe LocalDate.of(2026, 12, 5)
    }

    @Test
    fun `cut-off day itself belongs to the new period`() {
        val window = StatementCycle.windowContaining(LocalDate.of(2026, 12, 5), statementDay = 5)

        window.start shouldBe LocalDate.of(2026, 12, 5)
    }

    @Test
    fun `last closed period ends at the most recent cut-off`() {
        val window = StatementCycle.lastClosedWindow(LocalDate.of(2026, 12, 7), statementDay = 5)

        window.start shouldBe LocalDate.of(2026, 11, 5)
        window.endExclusive shouldBe LocalDate.of(2026, 12, 5)
        window.lastDay shouldBe LocalDate.of(2026, 12, 4)
    }

    @Test
    fun `last closed period before the cut-off is the previous month`() {
        val window = StatementCycle.lastClosedWindow(LocalDate.of(2026, 12, 3), statementDay = 5)

        window.start shouldBe LocalDate.of(2026, 10, 5)
        window.endExclusive shouldBe LocalDate.of(2026, 11, 5)
    }

    @Test
    fun `cut-off day is clamped so february works`() {
        StatementCycle.clampDay(31) shouldBe 28
        StatementCycle.clampDay(0) shouldBe 1

        val window = StatementCycle.windowContaining(LocalDate.of(2026, 3, 1), statementDay = 31)

        window.start shouldBe LocalDate.of(2026, 2, 28)
        window.endExclusive shouldBe LocalDate.of(2026, 3, 28)
    }

    @Test
    fun `year boundary is handled`() {
        val window = StatementCycle.lastClosedWindow(LocalDate.of(2027, 1, 2), statementDay = 20)

        window.start shouldBe LocalDate.of(2026, 11, 20)
        window.endExclusive shouldBe LocalDate.of(2026, 12, 20)
    }
}
