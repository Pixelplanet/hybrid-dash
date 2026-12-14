package com.tomwi.hybriddash.auto

import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.navigation.model.NavigationTemplate
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The Car App Library validates templates when they are built, so this guards the host-enforced limits. */
class TemplateConstraintsTest {
    @Test fun `navigation template accepts a text-only action strip`() {
        val action = Action.Builder().setTitle("Thermal").setOnClickListener { }.build()
        assertNotNull(NavigationTemplate.Builder().setActionStrip(ActionStrip.Builder().addAction(action).build()).build())
    }

    @Test fun `navigation template accepts view toggle, mode cycle, and reconnect actions`() {
        val toggle = Action.Builder().setTitle("Battery").setOnClickListener { }.build()
        val mode = Action.Builder().setTitle("Mode").setOnClickListener { }.build()
        val reconnect = Action.Builder().setTitle("Reconnect").setOnClickListener { }.build()
        val strip = ActionStrip.Builder().addAction(toggle).addAction(mode).addAction(reconnect).build()
        assertNotNull(NavigationTemplate.Builder().setActionStrip(strip).build())
    }
}
