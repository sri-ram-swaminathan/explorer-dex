package com.sri.explorerdex.ai

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

/** What Gemma can do on the device. The app implements these against GPS + offline maps. */
interface DexActions {
    fun whereAmI(): String
    fun findPlaces(query: String): String
    fun navigateTo(query: String): String
    fun stopNavigation(): String
    fun setMaps(on: Boolean): String
}

class DexTools(private val a: DexActions) : ToolSet {
    @Tool(description = "Get the user's current position from GPS and the offline map.")
    fun where_am_i(): String = a.whereAmI()

    @Tool(description = "Find nearby places on the offline map and show them on screen.")
    fun find_places(
        @ToolParam(description = "A kind of place such as hospital, drinking water, bus station, hotel, or a place name.") query: String,
    ): String = a.findPlaces(query)

    @Tool(description = "Start on-foot directions to the nearest place matching the query. The route is drawn on the map and turns are announced while walking.")
    fun navigate_to(
        @ToolParam(description = "The destination: a kind of place (e.g. pharmacy) or a place name.") query: String,
    ): String = a.navigateTo(query)

    @Tool(description = "Stop the current walking directions.")
    fun stop_navigation(): String = a.stopNavigation()

    @Tool(description = "Switch the offline map feature on or off.")
    fun set_maps(@ToolParam(description = "true to switch maps on, false to switch them off.") on: Boolean): String =
        a.setMaps(on)
}
