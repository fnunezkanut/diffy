package com.github.fnunezkanut.bbcloud.ui.gitview

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class CommitGraphGeometryTest {
    @Test
    fun `graphElbow - should bend a bottom edge to the right after the horizontal part`() {
        // WHEN
        val elbow = graphElbow(nodeX = 10f, middleY = 11f, laneX = 24f, outerY = 22f, preferredRadius = 10f, nodeFirst = true)

        // THEN
        assertSoftly(elbow) {
            radius shouldBe 10f
            start shouldBe GraphPoint(x = 10f, y = 11f)
            cornerStart shouldBe GraphPoint(x = 14f, y = 11f)
            corner shouldBe GraphPoint(x = 24f, y = 11f)
            cornerEnd shouldBe GraphPoint(x = 24f, y = 21f)
            end shouldBe GraphPoint(x = 24f, y = 22f)
        }
    }

    @Test
    fun `graphElbow - should run a top edge down the lane and then horizontally into the node`() {
        // WHEN
        val elbow = graphElbow(nodeX = 10f, middleY = 11f, laneX = 24f, outerY = 0f, preferredRadius = 10f, nodeFirst = false)

        // THEN
        assertSoftly(elbow) {
            start shouldBe GraphPoint(x = 24f, y = 0f)
            cornerStart shouldBe GraphPoint(x = 24f, y = 1f)
            corner shouldBe GraphPoint(x = 24f, y = 11f)
            cornerEnd shouldBe GraphPoint(x = 14f, y = 11f)
            end shouldBe GraphPoint(x = 10f, y = 11f)
        }
    }

    @Test
    fun `graphElbow - should place the corner points on the node side for an edge to the left`() {
        // WHEN
        val elbow = graphElbow(nodeX = 38f, middleY = 11f, laneX = 24f, outerY = 22f, preferredRadius = 10f, nodeFirst = true)

        // THEN
        assertSoftly(elbow) {
            cornerStart.x shouldBeGreaterThan corner.x
            cornerStart shouldBe GraphPoint(x = 34f, y = 11f)
        }
    }

    @Test
    fun `graphElbow - should clamp the radius to the half row height and to the horizontal distance`() {
        // WHEN
        val tallLimited = graphElbow(nodeX = 10f, middleY = 11f, laneX = 80f, outerY = 22f, preferredRadius = 100f, nodeFirst = true)
        val wideLimited = graphElbow(nodeX = 10f, middleY = 11f, laneX = 13f, outerY = 22f, preferredRadius = 100f, nodeFirst = true)

        // THEN
        assertSoftly {
            tallLimited.radius shouldBe 11f
            wideLimited.radius shouldBe 3f
        }
    }

    @Test
    fun `control points - should lie on the straight lines toward the corner`() {
        // WHEN
        val elbow = graphElbow(nodeX = 10f, middleY = 11f, laneX = 24f, outerY = 22f, preferredRadius = 10f, nodeFirst = true)

        // THEN
        assertSoftly(elbow) {
            control1.y shouldBe 11f
            control2.x shouldBe 24f
            control1.x shouldBeGreaterThan cornerStart.x
            control2.y shouldBeGreaterThan corner.y
        }
    }
}