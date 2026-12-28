// Adapted from Wisp (MIT). See NOTICE and assets/NSPAM-LICENSE.txt.
package org.dergigi.feather.nspam

import android.content.res.AssetManager
import com.vitorpamplona.quartz.nip01Core.core.Event
import java.io.DataInputStream
import kotlin.math.exp

/** Fixed-layout inference data from scripts/pack-nspam.py. One background worker owns the scratch space. */
internal class NSpamModel(assets: AssetManager) {
    private val features = FloatArray(NSpamFeatures.TOTAL)
    private val x = FloatArray(4)
    private val y = FloatArray(4)
    private val trees: List<Tree>

    init {
        trees = DataInputStream(assets.open("nspam.bin").buffered()).use { input ->
            require(input.readInt() == 0x4e535031) // NSP1
            for (i in x.indices) x[i] = input.readFloat()
            for (i in y.indices) y[i] = input.readFloat()
            List(500) { Tree(input) }
        }
    }

    private class Tree(input: DataInputStream) {
        private val index = IntArray(62) { input.readInt() }
        private val threshold = FloatArray(62) { input.readFloat() }
        private val left = ByteArray(62).also { input.readFully(it) }
        private val right = ByteArray(62).also { input.readFully(it) }
        private val leaves = FloatArray(63) { input.readFloat() }

        fun margin(features: FloatArray): Double {
            var node = 0
            while (node >= 0) {
                val child = if (features[index[node]] <= threshold[node]) left[node] else right[node]
                node = child.toInt()
            }
            return leaves[-node - 1].toDouble()
        }
    }

    fun score(replies: List<Event>): Float {
        NSpamFeatures.extractFeatures(replies, features)
        val score = (1.0 / (1.0 + exp(-trees.sumOf { it.margin(features) }))).toFloat()
        if (score <= x.first()) return y.first()
        for (i in 1 until x.size) {
            if (score < x[i]) {
                val t = (score - x[i - 1]) / (x[i] - x[i - 1])
                return y[i - 1] + t * (y[i] - y[i - 1])
            }
        }
        return y.last()
    }
}
