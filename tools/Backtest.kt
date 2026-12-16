import com.idxtascope.analysis.*
import java.io.File
import java.util.Locale

/**
 * Walk-forward check of the Edwards & Magee signals on downloaded daily data.
 * Usage: Backtest <dataDir> [horizonBars=20] [stepBars=5]
 * For every ticker and every [step] bars it analyses only the data available at that time, then records the
 * forward return over [horizon] bars. The first 60% of observations (in time) are "train", the rest "test":
 * pick parameters on train and only trust them if test agrees. Past performance says little about the future.
 */
data class Obs(val ticker: String, val idx: Int, val signal: Signal, val fwd: Double, val patterns: List<PatternResult>)

fun load(f: File): List<Candle> = f.readLines().drop(1).mapNotNull { l ->
    val p = l.split(",")
    if (p.size < 6) null else Candle(p[0].toLong(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble().toLong())
}

fun observe(series: Map<String, List<Candle>>, horizon: Int, step: Int): Pair<List<Obs>, List<Obs>> {
    val train = mutableListOf<Obs>(); val test = mutableListOf<Obs>()
    for ((t, c) in series) {
        val pts = (250 until c.size - horizon step step).toList()
        val cut = (pts.size * 0.6).toInt()
        pts.forEachIndexed { k, i ->
            val a = Analyzer.analyze(c.subList(maxOf(0, i - 399), i + 1))
            val o = Obs(t, i, a.signal, c[i + horizon].close / c[i].close - 1, a.patterns)
            if (k < cut) train += o else test += o
        }
    }
    return train to test
}

class Stat(val n: Int, val buyN: Int, val sellN: Int, val buyMean: Double, val sellMean: Double, val buyHit: Double, val base: Double) {
    val spread get() = buyMean - sellMean
}

fun stat(o: List<Obs>): Stat {
    val buys = o.filter { it.signal == Signal.BUY || it.signal == Signal.STRONG_BUY }
    val sells = o.filter { it.signal == Signal.SELL || it.signal == Signal.STRONG_SELL }
    fun m(l: List<Obs>) = if (l.isEmpty()) 0.0 else l.map { it.fwd }.average()
    return Stat(o.size, buys.size, sells.size, m(buys), m(sells),
        if (buys.isEmpty()) 0.0 else buys.count { it.fwd > 0 }.toDouble() / buys.size, m(o))
}

fun pc(v: Double) = String.format(Locale.US, "%+.2f%%", v * 100)

fun main(args: Array<String>) {
    val dir = File(args.getOrElse(0) { "data" })
    val horizon = args.getOrNull(1)?.toInt() ?: 20
    val step = args.getOrNull(2)?.toInt() ?: 5
    val series = dir.listFiles { f -> f.extension == "csv" }!!.sorted().associate { it.nameWithoutExtension to load(it) }
        .filterValues { it.size > 250 + horizon + 50 }
    require(series.isNotEmpty()) { "No usable CSV files in $dir" }
    println("# Backtest: ${series.size} tickers, horizon $horizon bars, step $step\n")

    // 1) Defaults: signal buckets + pattern hit rates
    Analyzer.params = Params()
    val (tr, te) = observe(series, horizon, step)
    println("## Default parameters\n")
    println("| set | obs | all-bars avg fwd | BUY n | BUY avg | BUY win% | SELL n | SELL avg | BUY-SELL |\n|---|---|---|---|---|---|---|---|---|")
    for ((name, o) in listOf("train" to tr, "test" to te)) {
        val s = stat(o)
        println("| $name | ${s.n} | ${pc(s.base)} | ${s.buyN} | ${pc(s.buyMean)} | ${"%.0f".format(Locale.US, s.buyHit * 100)}% | ${s.sellN} | ${pc(s.sellMean)} | ${pc(s.spread)} |")
    }
    println("\n### Confirmed patterns (first sighting only), directional hit rate over $horizon bars\n")
    println("| pattern | n | hit% | avg signed fwd |\n|---|---|---|---|")
    val seen = HashSet<String>()
    val byName = HashMap<String, MutableList<Double>>()
    for (o in tr + te) for (p in o.patterns) {
        if (!p.confirmed || p.bias == Bias.NEUTRAL) continue
        if (!seen.add("${o.ticker}|${p.name}|${p.endIdx}|${o.idx - p.endIdx}".substringBeforeLast('|'))) continue
        byName.getOrPut(p.name) { mutableListOf() } += if (p.bias == Bias.BULLISH) o.fwd else -o.fwd
    }
    for ((n, v) in byName.toSortedMap()) println("| $n | ${v.size} | ${"%.0f".format(Locale.US, v.count { it > 0 }.toDouble() / v.size * 100)}% | ${pc(v.average())} |")

    // 2) Parameter sweep
    println("\n## Parameter sweep (ranked by TRAIN buy-sell spread; trust only if TEST agrees)\n")
    println("| pivotW | minSwing | patBreak | train spread | train BUY/SELL n | test spread | test BUY/SELL n |\n|---|---|---|---|---|---|---|")
    val rows = mutableListOf<Triple<Params, Stat, Stat>>()
    for (w in listOf(3, 4, 5)) for (ms in listOf(0.03, 0.04, 0.06)) for (pb in listOf(0.01, 0.02, 0.03)) {
        val p = Params(pivotWindow = w, minSwing = ms, patternBreak = pb)
        Analyzer.params = p
        val (a, b) = observe(series, horizon, step)
        rows += Triple(p, stat(a), stat(b))
    }
    Analyzer.params = Params()
    rows.filter { it.second.buyN >= 30 && it.second.sellN >= 30 }.sortedByDescending { it.second.spread }.take(12).forEach { (p, a, b) ->
        println("| ${p.pivotWindow} | ${p.minSwing} | ${p.patternBreak} | ${pc(a.spread)} | ${a.buyN}/${a.sellN} | ${pc(b.spread)} | ${b.buyN}/${b.sellN} |")
    }
}
