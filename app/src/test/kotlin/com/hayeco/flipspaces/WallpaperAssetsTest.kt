package com.hayeco.flipspaces

import com.hayeco.flipspaces.core.spatial.Wallpaper
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unreleased (users: the wallpapers look low quality and bland): each of Pocket XR's scenes is a shader in
 * assets/wallpaper with its phone preview beside it, and the new switches are in every language.
 */
class WallpaperAssetsTest {
    private val main = sequenceOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val dir = File(main, "assets/wallpaper")

    @Test fun everySceneHasItsShaderAndPreview() {
        for (f in listOf("common.glsl", "live.vert", "bake.vert", "main_live.glsl", "main_bake_sky.glsl", "main_bake_ridges.glsl", "main_bake_living.glsl", "main_bake_still.glsl", "main_still.glsl")) {
            assertTrue("$f is missing", File(dir, f).isFile)
        }
        for (scene in Wallpaper.Scene.entries.filter { it.painted }) {
            val src = File(dir, "${scene.shader}.glsl").readText()
            for (fn in listOf("vec4 bakeSky(vec3 d)", "vec4 bakeRidges(float az)", "vec4 bakeLiving(vec3 d, float t)", "vec3 live(vec3 d, float pix)")) {
                assertTrue("${scene.key} has no $fn", src.contains(fn))
            }
            // A version line belongs only at the very top, which WallpaperLoader adds.
            assertTrue("${scene.key} has its own #version", !src.contains("#version"))
            val preview = File(dir, "previews/${scene.shader}.jpg")
            assertTrue("${scene.key} has no preview", preview.isFile && preview.length() in 5_000L..400_000L)
            val first = File(dir, "first/${scene.shader}.jpg")
            assertTrue("${scene.key} has no first picture", first.isFile && first.length() in 5_000L..600_000L)
        }
    }

    @Test fun thePreviewToolHasTheSameTimes() {
        val json = File(main, "../../../tools/wallpaper-preview/living.json").readText()
        for (scene in Wallpaper.Scene.entries.filter { it.livingS > 0 }) {
            assertTrue("living.json: ${scene.key}", json.contains("\"${scene.key}\":${scene.livingS}"))
        }
    }

    @Test fun aSceneMadeLighterSaysHow() {
        for (scene in Wallpaper.Scene.entries.filter { it.painted }) {
            val src = File(dir, "${scene.shader}.glsl").readText()
            assertTrue(scene.key, src.contains("#ifdef LIGHT") == scene.lightens)
        }
        // #version has to stay the first line.
        val light = Wallpaper.Live.light("#version 300 es\nvoid main() {}")
        assertTrue(light, light == "#version 300 es\n#define LIGHT\nvoid main() {}")
    }

    @Test fun theScenesAndSwitchesAreTranslated() {
        val names = Wallpaper.Scene.entries.filter { it.painted }.map { "wallpaper_${it.key}" } + listOf("wallpaper_darken", "wallpaper_darken_help", "wallpaper_motion", "wallpaper_motion_help", "wallpaper_motion_held")
        val files = File(main, "res").listFiles()!!.filter { it.name.startsWith("values") }.map { File(it, "wallpaper_strings.xml") }.filter { it.isFile }
        assertTrue(files.size >= 14)
        for (f in files) {
            val text = f.readText()
            for (n in names) assertTrue("${f.parentFile.name} has no $n", text.contains("name=\"$n\""))
        }
    }
}
