package com.arpit.airajarvis

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

class PatternOracleEngine(private val db: AiraMemoryDb) {

    fun evaluateNow(): String {
        val events = db.getEvents(600)
        val (right30, total30) = db.getAccuracyStats()
        val accPct = if (total30 > 0) (right30 * 100) / total30 else 0

        val uniqueDays = events.map {
            val c = Calendar.getInstance().apply { timeInMillis = it.ts }
            "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
        }.toSet().size

        val nowCal = Calendar.getInstance()
        val curHour = nowCal.get(Calendar.HOUR_OF_DAY)
        val isWeekend = nowCal.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.SATURDAY, Calendar.SUNDAY)

        val hourCounts = HashMap<String, Int>()
        val markov = HashMap<String, HashMap<String, Int>>()
        val focusByHour = HashMap<Int, Int>()
        val distractByHour = HashMap<Int, Int>()
        val wakeHours = mutableListOf<Int>()
        val sleepHours = mutableListOf<Int>()
        var studyBlocksToday = 0
        var studyBlocksLast3d = 0
        var studyBlocksPrev3d = 0
        val nowMs = System.currentTimeMillis()
        val todayDay = nowCal.get(Calendar.DAY_OF_YEAR)

        val chrono = events.reversed()
        for (i in chrono.indices) {
            val ev = chrono[i]
            val c = Calendar.getInstance().apply { timeInMillis = ev.ts }
            val h = c.get(Calendar.HOUR_OF_DAY)
            val ageDays = (nowMs - ev.ts) / 86_400_000L

            if (kotlin.math.abs(h - curHour) <= 1) {
                hourCounts[ev.key] = (hourCounts[ev.key] ?: 0) + 1
            }
            if (ev.type == "focus" || ev.type == "study" || ev.key.contains("focus")) {
                focusByHour[h] = (focusByHour[h] ?: 0) + 1
                if (c.get(Calendar.DAY_OF_YEAR) == todayDay) studyBlocksToday++
                if (ageDays < 3) studyBlocksLast3d++ else if (ageDays < 6) studyBlocksPrev3d++
            }
            if (ev.type == "distraction" || ev.key.contains("reel") || ev.key.contains("shorts")) {
                distractByHour[h] = (distractByHour[h] ?: 0) + 1
            }
            if (h in 5..10) wakeHours.add(h)
            if (h >= 22 || h <= 2) sleepHours.add(h)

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
        val nextHrDistract = distractByHour[(curHour + 1) % 24] ?: 0

        val topAction = hourTop?.key ?: markovTop?.key ?: ""
        val totalInSlot = hourCounts.values.sum().coerceAtLeast(1)
        val rawConf = if (hourTop != null) ((hourTop.value * 100) / totalInSlot).coerceIn(30, 94) else 0
        // Calibrate with actual hit-rate when >= 5 checked predictions exist
        val calibratedConf = if (total30 >= 5) ((rawConf * 0.6) + (accPct * 0.4)).toInt().coerceIn(30, 95) else rawConf

        val isLearning = uniqueDays < 7 || calibratedConf < 60 || topAction.isEmpty()
        val confLabel = when {
            isLearning || calibratedConf < 60 -> "Low"
            calibratedConf < 80 -> "Medium"
            else -> "High"
        }

        // Anomaly & overload drift (purely study-hours trend, never mood!)
        val anomaly = if (!isLearning && lastKey.isNotEmpty() && hourTop != null && lastKey != hourTop.key) {
            "Tumne apna usual ${curHour}:00 pattern toda ('$lastKey' instead of '${hourTop.key}')."
        } else ""

        val overloadDrift = when {
            studyBlocksLast3d > studyBlocksPrev3d + 4 -> "High load trend (+${studyBlocksLast3d - studyBlocksPrev3d} sessions vs prev 3d) — short breaks mat skip karo."
            studyBlocksPrev3d > studyBlocksLast3d + 4 -> "Focus volume dip (-${studyBlocksPrev3d - studyBlocksLast3d} sessions vs prev 3d)."
            else -> "Steady pace."
        }

        val estWake = if (wakeHours.isNotEmpty()) "${wakeHours.average().toInt()}:00" else "Learning"
        val estSleep = if (sleepHours.isNotEmpty()) "${sleepHours.average().toInt()}:00" else "Learning"

        val evidence = JSONArray()
        if (hourTop != null) evidence.put("${curHour}:00 window me '${hourTop.key}' ${hourTop.value}× observe hua")
        if (markovTop != null && lastKey.isNotEmpty()) evidence.put("'$lastKey' ke baad '${markovTop.key}' (${markovTop.value}×) aata hai")
        if (bestFocusHr != null) evidence.put("Best focus window: ${bestFocusHr}:00 ke aas-paas")
        if (evidence.length() == 0) evidence.put("${events.size} on-device signals · Day ${uniqueDays.coerceAtLeast(1)}/7")

        val predId = if (!isLearning) db.savePrediction(topAction, calibratedConf, evidence.toString()) else -1L
        val summaryLine = if (isLearning) {
            "Abhi seekh rahi hoon (day ${uniqueDays.coerceAtLeast(1)}/7)."
        } else {
            "Estimate ($confLabel · $calibratedConf%): agla likely habit '$topAction'."
        }

        val sixPredictions = JSONObject().apply {
            put("nextHourDistractionRisk", if (isLearning) "Abhi seekh rahi hoon" else if (nextHrDistract >= 3) "High ($nextHrDistract past signals)" else "Low")
            put("bestStudyWindow", if (bestFocusHr != null) "${bestFocusHr}:00 - ${(bestFocusHr + 2) % 24}:00" else "Abhi seekh rahi hoon")
            put("todayTargetCompletion", "Completed $studyBlocksToday focus blocks today")
            put("tomorrowWakeSleepEstimate", "Wake ~$estWake · Sleep ~$estSleep")
            put("weeklyForecast", if (isWeekend) "Weekend pace observed" else "Weekday routine observed")
            put("studyHoursDrift", overloadDrift)
        }

        return JSONObject().apply {
            put("predictionId", predId)
            put("isLearning", isLearning)
            put("daysObserved", uniqueDays)
            put("signalCount", events.size)
            put("prediction", summaryLine)
            put("confidence", calibratedConf)
            put("confidenceLabel", confLabel)
            put("evidence", evidence)
            put("anomaly", anomaly)
            put("predictions6", sixPredictions)
            put("accuracyPct", accPct)
            put("accuracyMeter", if (total30 > 0) "Pichhle $total30 me $right30 sahi ($accPct%)" else "Abhi feedback collect ho raha hai")
            put("accuracyTotal", total30)
            put("bestFocusHour", bestFocusHr ?: -1)
            put("isWeekend", isWeekend)
            put("disclaimer", "Calibrated local habit estimate — never a certainty. Raw logs never leave your phone.")
        }.toString()
    }
}
