package com.arpit.airajarvis

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

class PatternOracleEngine(private val db: AiraMemoryDb) {

    fun evaluateNow(): String {
        val events = db.getEvents(500)
        val (right, totalChecked) = db.getAccuracyStats()
        val accPct = if (totalChecked > 0) (right * 100) / totalChecked else 0

        val uniqueDays = events.map {
            val c = Calendar.getInstance().apply { timeInMillis = it.ts }
            "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
        }.toSet().size

        val nowCal = Calendar.getInstance()
        val curHour = nowCal.get(Calendar.HOUR_OF_DAY)
        val isWeekend = nowCal.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.SATURDAY, Calendar.SUNDAY)

        // 1. Frequency by hour-of-day (+/- 1h window)
        val hourCounts = HashMap<String, Int>()
        val markov = HashMap<String, HashMap<String, Int>>()
        val focusByHour = HashMap<Int, Int>()

        val chrono = events.reversed()
        for (i in chrono.indices) {
            val ev = chrono[i]
            val c = Calendar.getInstance().apply { timeInMillis = ev.ts }
            val h = c.get(Calendar.HOUR_OF_DAY)
            if (kotlin.math.abs(h - curHour) <= 1) {
                hourCounts[ev.key] = (hourCounts[ev.key] ?: 0) + 1
            }
            if (ev.type == "focus" || ev.key.contains("study")) {
                focusByHour[h] = (focusByHour[h] ?: 0) + 1
            }
            if (i + 1 < chrono.size) {
                val next = chrono[i + 1]
                val m = markov.getOrPut(ev.key) { HashMap() }
                m[next.key] = (m[next.key] ?: 0) + 1
            }
        }

        val lastKey = chrono.lastOrNull()?.key ?: ""
        val markovTop = markov[lastKey]?.maxByOrNull { it.value }
        val hourTop = hourCounts.maxByOrNull { it.value }
        val bestFocusHr = focusByHour.maxByOrNull { it.value }?.key

        val topAction = hourTop?.key ?: markovTop?.key ?: ""
        val totalInSlot = hourCounts.values.sum().coerceAtLeast(1)
        val rawConf = if (hourTop != null) ((hourTop.value * 100) / totalInSlot).coerceIn(30, 95) else 0

        val isLearning = uniqueDays < 7 || rawConf < 60 || topAction.isEmpty()
        val evidence = JSONArray()
        if (hourTop != null) {
            evidence.put("Is time window (${curHour}:00) me '${hourTop.key}' ${hourTop.value} baar observe hua")
        }
        if (markovTop != null && lastKey.isNotEmpty()) {
            evidence.put("'$lastKey' ke baad aksar '${markovTop.key}' (${markovTop.value}×) hota hai")
        }
        if (bestFocusHr != null) {
            evidence.put("Best focus window: ${bestFocusHr}:00 ke aas-paas")
        }
        if (evidence.length() == 0) {
            evidence.put("${events.size} local signals · ${uniqueDays}/7 days collected on-device")
        }

        val predId = if (!isLearning) {
            db.savePrediction(topAction, rawConf, evidence.toString())
        } else -1L

        return JSONObject().apply {
            put("predictionId", predId)
            put("isLearning", isLearning)
            put("daysObserved", uniqueDays)
            put("signalCount", events.size)
            put("prediction", if (isLearning) "Abhi seekh rahi hoon (${uniqueDays}/7 days)" else "Likely next habit: $topAction")
            put("confidence", if (isLearning) rawConf else rawConf)
            put("evidence", evidence)
            put("accuracyPct", accPct)
            put("accuracyTotal", totalChecked)
            put("bestFocusHour", bestFocusHr ?: -1)
            put("isWeekend", isWeekend)
            put("disclaimer", "Habit pattern estimate — not a future guarantee. Raw logs stay on your phone.")
        }.toString()
    }
}
