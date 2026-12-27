package com.astra.app.field

import com.astra.app.astro.ImageStar
import com.astra.app.astro.PlateSolver
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.*

class PlateSolverTest {
    @Test fun recoversSyntheticJ2000Field() {
        val assets=File("src/main/assets/sky")
        val lines=File(assets,"stars.tsv").readLines()
        val ra0=Math.toRadians(83.8); val dec0=Math.toRadians(-5.4)
        val stars=lines.mapNotNull { line ->
            val p=line.split('\t'); val ra=Math.toRadians(p[1].toDouble()); val dec=Math.toRadians(p[2].toDouble())
            val d=sin(dec0)*sin(dec)+cos(dec0)*cos(dec)*cos(ra-ra0)
            if (d <= 0) null else {
                val x=cos(dec)*sin(ra-ra0)/d
                val y=(cos(dec0)*sin(dec)-sin(dec0)*cos(dec)*cos(ra-ra0))/d
                val u=400+x*3000; val v=300-y*3000
                if (u in 10.0..790.0 && v in 10.0..590.0) ImageStar(u,v) else null
            }
        }.take(30)
        assertTrue(stars.size >= 10)
        val solver=PlateSolver(File(assets,"stars.tsv").inputStream(),File(assets,"triangles.bin").inputStream())
        val result=solver.solve(stars,800,600)
        assertNotNull(result)
        assertTrue(abs(result!!.ra-83.8) < 2 && abs(result.dec+5.4) < 2)
        assertTrue(result.matches >= 7)
    }
}
