package dev.airdesk.vr

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos

/**
 * Background: Lake/Moon/Dunes procedural shaders, 5 4K photo panoramas, or real-world camera passthrough.
 * GL thread only.
 */
class Environment(private val drawQuad: () -> Unit, private val assets: AssetManager? = null) {
    private val generator = Program(Shaders.SCREEN_V, Shaders.ENV_F)
    private val sky = Program(Shaders.SCREEN_V, Shaders.SKY_F)
    private var pano: Target? = null
    private var cameraTex = 0
    private var cameraSize = 0 to 0

    private var shown = -1
    private var wanted = CAMERA
    private var tile = -1
    var fade = 0f
        private set
    private var panoKind = -1
    private var genKind = -1
    var immersion = 0f
    var immersionKind = 0
    private var immersionNow = 0f
    private val immersionCenter = floatArrayOf(0f, 0f, -1f)
    var dim = 0f
    private var dimNow = 0f
    var camTanX = DEFAULT_CAM_TAN_X
    var camTanY = DEFAULT_CAM_TAN_Y
    var camFlip = false
    var camMirror = false
    val camReproj = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private var envTime = 0f

    private val blendPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.BLEND_F) }.getOrNull()
    private val shade get() = fade * (1f - 0.8f * dimNow)

    fun immersionToward(yaw: Float) {
        Panel.direction(yaw, 0f, immersionCenter)
    }

    private val roomPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.ROOM_F) }
        .onFailure { Log.e("VYRA", "room painter", it) }.getOrNull()
    private val cameraUv = FloatArray(8)
    private val cameraBounds = FloatArray(4)
    private var liveTexture = 0
    private var roomPano: Target? = null
    private var roomFrames = 0
    private var paintTick = 0
    private var genTick = 0
    private val live = FloatArray(16)
    private val lens = FloatArray(4)

    val realWorld get() = shown == CAMERA
    val isCamera get() = shown == CAMERA && roomPano == null
    val texture
        get() = when {
            shown == CAMERA -> roomPano?.tex ?: cameraTex
            else -> pano?.tex ?: 0
        }

    fun select(kind: Int) {
        wanted = kind.coerceIn(0, MAX_KIND)
    }

    fun thumbnail(kind: Int): Int {
        val preview = PHOTO_FILES.getOrNull(kind - PHOTO_BASE)?.let { "env/${it}_thumb.jpg" }
        if (preview != null) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            val bmp = runCatching { assets?.open(preview)?.use { BitmapFactory.decodeStream(it) } }
                .onFailure { Log.e("VYRA", "env thumb $preview", it) }.getOrNull() ?: return 0
            return Gl.texture(bmp).also { bmp.recycle() }
        }
        val t = Target(384, 240, mipmaps = true)
        t.bind()
        generator.use()
        glUniform1i(generator["uKind"], kind)
        glUniform1i(generator["uThumb"], 1)
        glDisable(GL_BLEND)
        drawQuad()
        Gl.bind(0, t.tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        return t.tex
    }

    fun update(dt: Float) {
        envTime = (envTime + dt) % 3600f
        if (shown != wanted) {
            fade = (fade - dt * 3f).coerceAtLeast(0f)
            if (fade > 0f) return
            if (wanted == CAMERA) {
                if (cameraTex == 0 && roomPano == null) return
                shown = CAMERA
                return
            }
            if (generate(wanted)) shown = wanted
        } else {
            fade = (fade + dt * 1.2f).coerceAtMost(1f)
        }
        if (shown == CAMERA && immersion > 0f && genTick++ % 2 == 0) generate(immersionKind)
        val ready = shown == CAMERA && panoKind == immersionKind && blendPainter != null
        immersionNow += ((if (ready) immersion else 0f) - immersionNow) * (1f - kotlin.math.exp(-dt * 2.2f))
        if (immersionNow < 0.002f && immersion == 0f) immersionNow = 0f
        dimNow += (dim - dimNow) * (1f - kotlin.math.exp(-dt * 3f))
    }

    private fun generate(kind: Int): Boolean {
        if (panoKind == kind) return true
        val photo = PHOTO_FILES.getOrNull(kind - PHOTO_BASE)
        if (photo != null) {
            loadPhoto(kind, photo)
            return true
        }
        if (genKind != kind) {
            genKind = kind
            panoKind = -1
            tile = -1
        }
        val target = pano ?: Target(PANO_W, PANO_H, mipmaps = true, repeat = true).also { pano = it }
        tile++
        target.bind()
        glEnable(GL_SCISSOR_TEST)
        glScissor(tile % COLS * TILE, tile / COLS * TILE, TILE, TILE)
        generator.use()
        glUniform1i(generator["uKind"], kind)
        glUniform1i(generator["uThumb"], 0)
        glDisable(GL_BLEND)
        drawQuad()
        glDisable(GL_SCISSOR_TEST)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glEnable(GL_BLEND)
        if (tile < COLS * ROWS - 1) return false
        Gl.bind(0, target.tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        panoKind = kind
        tile = -1
        return true
    }

    private fun loadPhoto(kind: Int, name: String) {
        genKind = kind
        panoKind = -1
        tile = -1
        val target = pano ?: Target(PANO_W, PANO_H, mipmaps = true, repeat = true).also { pano = it }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        val bmp = runCatching { assets?.open("env/$name.jpg")?.use { BitmapFactory.decodeStream(it) } }
            .onFailure { Log.e("VYRA", "env photo $name", it) }.getOrNull()
        if (bmp == null) {
            Log.e("VYRA", "env photo $name could not be loaded")
            target.bind()
            glDisable(GL_SCISSOR_TEST)
            glDisable(GL_BLEND)
            glClearColor(0f, 0f, 0f, 1f)
            glClear(GL_COLOR_BUFFER_BIT)
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glEnable(GL_BLEND)
        } else {
            val full = if (bmp.width == PANO_W && bmp.height == PANO_H) bmp
            else Bitmap.createScaledBitmap(bmp, PANO_W, PANO_H, true).also { if (it !== bmp) bmp.recycle() }
            Gl.bind(0, target.tex)
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, full)
            full.recycle()
        }
        Gl.bind(0, target.tex)
        glGenerateMipmap(GL_TEXTURE_2D)
        panoKind = kind
    }

    fun dropRoom() {
        roomPano?.release()
        roomPano = null
        liveTexture = 0
        resetReadback()
    }

    fun paintRoom(room: Room, motion: Float, bounds: FloatArray, stereo: Boolean) {
        room.cameraUv.copyInto(cameraUv)
        bounds.copyInto(cameraBounds)
        liveTexture = room.texture
        if (shown != CAMERA && wanted != CAMERA) return
        // Only a stereo lens sees beyond the live frame. Avoid the 4K panorama allocation in mono.
        val surround = stereo && roomPainter != null
        val width = if (surround) PANO_W else 1
        if (roomPano?.width != width) {
            roomPano?.release()
            roomPano = null
        }
        val target = roomPano ?: Target(width, if (surround) PANO_H else 1, mipmaps = surround, repeat = true).also {
            roomPano = it
            it.bind()
            glClearColor(0f, 0f, 0f, 0f)
            glClear(GL_COLOR_BUFFER_BIT)
        }
        val roomPainter = roomPainter
        room.cameraRotation.copyInto(live)
        room.lens.copyInto(lens)
        if (roomPainter == null || !stereo || !room.tracked || motion > 0.25f || paintTick++ % 2 != 0) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            return
        }
        target.bind()
        roomPainter.use()
        Gl.bind(0, room.texture, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        glUniform1i(roomPainter["uTex"], 0)
        glUniformMatrix4fv(roomPainter["uLive"], 1, false, live, 0)
        glUniform4fv(roomPainter["uLens"], 1, lens, 0)
        glUniform1i(roomPainter["uFlip"], if (camFlip) 1 else 0)
        glUniform1i(roomPainter["uMirror"], if (camMirror) 1 else 0)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnable(GL_SCISSOR_TEST)
        val pitch = asin((-live[9]).coerceIn(-1f, 1f))
        val yaw = atan2(-live[8], live[10])
        val half = 0.80f
        val y0 = (((pitch - half) / PI + 0.5) * PANO_H).toInt().coerceIn(0, PANO_H)
        val y1 = (((pitch + half) / PI + 0.5) * PANO_H).toInt().coerceIn(0, PANO_H)
        if (abs(pitch) > 0.6f) {
            glScissor(0, y0, PANO_W, y1 - y0)
            drawQuad()
        } else {
            val w = (half / cos(pitch + if (pitch > 0) 0.5f else -0.5f) / PI * PANO_W).toInt().coerceAtMost(PANO_W)
            val x0 = ((yaw / (2 * PI) + 0.5) * PANO_W).toInt() - w / 2
            for (shift in intArrayOf(-PANO_W, 0, PANO_W)) {
                val a = (x0 + shift).coerceIn(0, PANO_W)
                val c = (x0 + shift + w).coerceIn(0, PANO_W)
                if (c <= a) continue
                glScissor(a, y0, c - a, y1 - y0)
                drawQuad()
            }
        }
        glDisable(GL_SCISSOR_TEST)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        if (shown == CAMERA && roomFrames++ % 120 == 0) {
            Gl.bind(0, target.tex)
            glGenerateMipmap(GL_TEXTURE_2D)
        }
    }

    private val handPainter = runCatching { Program(Shaders.SCREEN_V, Shaders.HAND_F) }.getOrNull()
    private var handTarget: Target? = null
    private val pbo = IntArray(2)
    private val fences = LongArray(2)
    private var pboNext = 0
    private var pboSize = 0
    private var pboFallback = false
    private var pboMisses = 0

    fun resetReprojection() {
        camReproj[0] = 1f; camReproj[1] = 0f; camReproj[2] = 0f
        camReproj[3] = 0f; camReproj[4] = 1f; camReproj[5] = 0f
        camReproj[6] = 0f; camReproj[7] = 0f; camReproj[8] = 1f
    }

    fun resetReadback() {
        resetReprojection()
        for (i in fences.indices) {
            if (fences[i] != 0L) glDeleteSync(fences[i])
            fences[i] = 0L
        }
        pboNext = 0
        pboMisses = 0
    }

    fun startHands(w: Int, h: Int) {
        val painter = handPainter ?: return
        if (!pboFallback && fences[pboNext] != 0L) return
        val target = handTarget?.takeIf { it.width == w && it.height == h } ?: Target(w, h).also { handTarget?.release(); handTarget = it }
        if (!pboFallback && (pbo[0] == 0 || pboSize != w * h * 4)) {
            if (pbo[0] != 0) glDeleteBuffers(2, pbo, 0)
            glGenBuffers(2, pbo, 0)
            pboSize = w * h * 4
            for (id in pbo) {
                glBindBuffer(GL_PIXEL_PACK_BUFFER, id)
                glBufferData(GL_PIXEL_PACK_BUFFER, pboSize, null, GL_STREAM_READ)
            }
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0)
        }
        target.bind()
        glDisable(GL_BLEND)
        drawLive(painter, cameraBounds, true)
        if (!pboFallback) {
            glPixelStorei(GL_PACK_ALIGNMENT, 1)
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[pboNext])
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, 0)
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0)
            fences[pboNext] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            pboNext = 1 - pboNext
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glEnable(GL_BLEND)
    }

    fun takeHands(w: Int, h: Int, out: () -> ByteBuffer?): Boolean {
        val target = handTarget
        if (target?.width != w || target.height != h) {
            resetReadback()
            return false
        }
        if (pboFallback) {
            val buffer = out() ?: return false
            target.bind()
            buffer.clear()
            glPixelStorei(GL_PACK_ALIGNMENT, 1)
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buffer)
            buffer.rewind()
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            return true
        }
        for (k in 0..1) {
            val i = (pboNext + k) % 2
            val f = fences[i]
            if (f == 0L) continue
            val state = glClientWaitSync(f, 0, 0)
            if (state == GL_WAIT_FAILED) {
                glDeleteSync(f)
                fences[i] = 0L
                continue
            }
            if (state != GL_ALREADY_SIGNALED && state != GL_CONDITION_SATISFIED) continue
            glDeleteSync(f)
            fences[i] = 0L
            val buffer = out() ?: return false
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i])
            val mapped = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0, pboSize, GL_MAP_READ_BIT) as? ByteBuffer
            val ok = mapped != null
            if (mapped != null) {
                pboMisses = 0
                buffer.clear()
                buffer.put(mapped)
                buffer.flip()
                glUnmapBuffer(GL_PIXEL_PACK_BUFFER)
            } else if (++pboMisses >= 2) {
                pboFallback = true
            }
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0)
            return ok
        }
        return false
    }

    fun uploadCamera(bitmap: Bitmap) {
        val size = bitmap.width to bitmap.height
        if (cameraTex == 0 || size != cameraSize) {
            if (cameraTex != 0) Gl.delete(cameraTex)
            cameraTex = Gl.texture()
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
            cameraSize = size
        } else {
            Gl.bind(0, cameraTex)
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }
    }

    fun draw(head: FloatArray, tan: FloatArray) {
        glDisable(GL_BLEND)
        if (roomPano?.width == 1 && shown == CAMERA) {
            glClearColor(0.08f, 0.08f, 0.08f, 1f)
            glClear(GL_COLOR_BUFFER_BIT)
        } else drawSky(head, tan)
        glEnable(GL_BLEND)
        if (shown != CAMERA) return
        if (roomPano != null && handPainter != null) drawLive(handPainter, tan, false)
        val painter = blendPainter
        if (immersionNow > 0.003f && painter != null && panoKind == immersionKind) {
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
            painter.use()
            Gl.bind(0, pano!!.tex)
            glUniform1i(painter["uEnv"], 0)
            glUniformMatrix4fv(painter["uHead"], 1, false, head, 0)
            glUniform4fv(painter["uTan"], 1, tan, 0)
            glUniform1f(painter["uFade"], shade)
            glUniform1f(painter["uTime"], envTime)
            glUniform1i(painter["uLiveKind"], immersionKind)
            glUniform1f(painter["uAmount"], immersionNow)
            glUniform3fv(painter["uCenter"], 1, immersionCenter, 0)
            drawQuad()
        }
    }

    private fun drawSky(head: FloatArray, tan: FloatArray) {
        sky.use()
        Gl.bind(0, texture)
        glUniform1i(sky["uEnv"], 0)
        glUniformMatrix4fv(sky["uHead"], 1, false, head, 0)
        glUniform4fv(sky["uTan"], 1, tan, 0)
        glUniform1f(sky["uFade"], shade)
        glUniform1f(sky["uTime"], envTime)
        glUniform1i(sky["uLiveKind"], shown)
        glUniform1i(sky["uCamera"], if (isCamera) 1 else if (realWorld) 2 else 0)
        glUniform2f(sky["uCamTan"], camTanX, camTanY)
        glUniform1i(sky["uFlip"], if (camFlip) 1 else 0)
        glUniform1i(sky["uMirror"], if (camMirror) 1 else 0)
        glUniformMatrix3fv(sky["uCamReproj"], 1, false, camReproj, 0)
        drawQuad()
    }

    private fun drawLive(program: Program, view: FloatArray, readback: Boolean) {
        program.use()
        Gl.bind(0, liveTexture, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        glUniform1i(program["uTex"], 0)
        glUniform2fv(program["uUv[0]"], 4, cameraUv, 0)
        glUniform4fv(program["uBounds"], 1, cameraBounds, 0)
        glUniform4fv(program["uView"], 1, view, 0)
        glUniform1f(program["uFade"], if (readback) 1f else shade)
        glUniform1i(program["uReadback"], if (readback) 1 else 0)
        glUniform1i(program["uFlip"], if (camFlip) 1 else 0)
        glUniform1i(program["uMirror"], if (camMirror) 1 else 0)
        glUniformMatrix3fv(program["uCamReproj"], 1, false, if (readback) IDENTITY_MAT3 else camReproj, 0)
        drawQuad()
    }

    companion object {
        const val CAMERA = 3
        const val PHOTO_BASE = 4
        val PHOTO_FILES = arrayOf("forest", "meadow", "rocks", "night_bridge", "pure_sky")
        val PHOTO_NAMES = arrayOf("Forest", "Meadow", "Rocks", "Winter night", "Open sky")
        val MAX_KIND = PHOTO_BASE + PHOTO_FILES.size - 1
        const val DEFAULT_CAM_TAN_X = 0.694f
        const val DEFAULT_CAM_TAN_Y = 0.521f
        private const val PANO_W = 4096
        private const val PANO_H = 2048
        private const val TILE = 512
        private const val COLS = PANO_W / TILE
        private const val ROWS = PANO_H / TILE
        private val IDENTITY_MAT3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
}
