package com.amidexe.smplbike

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.UUID

class WorkoutPedalTraceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun readsChronologicalPartsAndKeepsWritingAfterRotation() {
        val trace = WorkoutPedalTrace(folder.newFolder(), "test", partBytes = 135)
        val id = UUID.randomUUID().toString()
        val first = "t=10 event=pedals torque=2750 fresh=true"
        val second = "t=20 event=assist_profile_start mode=Turbo"
        val third = "t=30 event=recorded_pedals watts=93.0"
        listOf(first, second, third).forEach { trace.append(id, it) }

        assertTrue(trace.contains(id))
        val output = ByteArrayOutputStream()
        assertTrue(trace.copy(id) { output })
        assertEquals(listOf(second, third), output.toString().lineSequence().filter { it.startsWith("t=") }.toList())
        trace.delete(id)
        assertFalse(trace.contains(id))
        assertFalse(trace.copy(id) { error("There is no trace to copy") })
    }

    @Test fun prunesOldRidesAndRejectsUnsafeFilenames() {
        val trace = WorkoutPedalTrace(folder.newFolder(), "test", keepRides = 2)
        val ids = List(6) { UUID.randomUUID().toString() }
        ids.forEach { trace.append(it, "event=start") }
        assertEquals(2, ids.count(trace::contains))
        assertTrue(trace.contains(ids.last()))
        assertFalse(trace.contains("../outside"))
        trace.append("../outside", "event=start")
        assertFalse(folder.root.resolve("outside.log").exists())
    }
}
