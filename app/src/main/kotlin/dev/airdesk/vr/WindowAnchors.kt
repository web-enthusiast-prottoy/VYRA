package dev.airdesk.vr

import android.util.Log
import com.google.ar.core.Anchor
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal object AnchorSpace {
    fun sceneFromAr(yaw: Float, origin: FloatArray): Pose =
        Pose.makeRotation(0f, sin(yaw / 2f), 0f, cos(yaw / 2f))
            .compose(Pose.makeTranslation(origin).inverse())

    // ARCore planes lie in local XZ. Preserve the original stand-off in anchor-local space.
    fun project(center: Pose, point: FloatArray, tolerance: Float): Pose? {
        val local = center.inverse().transformPoint(point)
        if (abs(local[1]) > tolerance) return null
        return center.compose(Pose.makeTranslation(local[0], 0f, local[2]))
    }
}

/** Session-owned placements. A null anchor is a pending request while tracking initializes. */
internal class WindowAnchors {
    private class Placement {
        var anchor: Anchor? = null
        val offset = FloatArray(3)
        var retryAfter = 0

        fun detach() {
            val old = anchor ?: return
            anchor = null
            runCatching { old.detach() }.onFailure { Log.w("VYRA", "detach anchor", it) }
        }
    }

    private val placements = mutableMapOf<Window3D, Placement>()
    private val arPoint = FloatArray(3)
    private val scenePoint = FloatArray(3)

    fun contains(window: Window3D) = window in placements

    fun commit(window: Window3D) {
        release(window)
        if (!window.closed) placements[window] = Placement()
    }

    fun release(window: Window3D) {
        placements.remove(window)?.detach()
    }

    fun clear() {
        for (placement in placements.values) placement.detach()
        placements.clear()
    }

    fun refresh(session: Session, arFromScene: Pose) {
        if (placements.isEmpty()) return
        val sceneFromAr = arFromScene.inverse()
        val iterator = placements.iterator()
        while (iterator.hasNext()) {
            val (window, placement) = iterator.next()
            if (window.closed) {
                placement.detach()
                iterator.remove()
                continue
            }
            if (placement.retryAfter > 0) {
                placement.retryAfter--
                continue
            }
            val target = window.panel.targetPos
            try {
                val current = placement.anchor
                when (current?.trackingState) {
                    TrackingState.PAUSED -> continue // Hold the last good placement.
                    TrackingState.STOPPED -> placement.detach()
                    TrackingState.TRACKING -> {
                        // Only position follows ARCore; suppress sub-4 mm anchor jitter so resting windows feel glued.
                        current.pose.transformPoint(placement.offset, 0, arPoint, 0)
                        sceneFromAr.transformPoint(arPoint, 0, scenePoint, 0)
                        val cur = window.panel.targetPos
                        val moveSq = (scenePoint[0] - cur[0]).let { it * it } +
                            (scenePoint[1] - cur[1]).let { it * it } +
                            (scenePoint[2] - cur[2]).let { it * it }
                        if (moveSq > 0.000016f) window.panel.followAnchor(scenePoint)
                        continue
                    }
                    null -> Unit
                }
                val point = arFromScene.transformPoint(target)
                val anchor = attach(session, point)
                placement.anchor = anchor
                anchor.pose.inverse().transformPoint(point, 0, placement.offset, 0)
            } catch (e: Exception) {
                placement.detach()
                placement.retryAfter = 30
                Log.w("VYRA", "Could not track window anchor", e)
            }
        }
    }

    private fun attach(session: Session, point: FloatArray): Anchor {
        var nearest: Plane? = null
        var pose = Pose.makeTranslation(point)
        var distance = 0.12f
        for (plane in session.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val center = plane.centerPose
            val projected = AnchorSpace.project(center, point, distance) ?: continue
            if (!plane.isPoseInPolygon(projected)) continue
            nearest = plane
            pose = projected
            distance = abs(center.inverse().transformPoint(point)[1])
        }
        if (nearest != null) {
            try {
                return nearest.createAnchor(pose)
            } catch (e: Exception) {
                Log.w("VYRA", "Plane unavailable, using a free-space anchor", e)
            }
        }
        return session.createAnchor(Pose.makeTranslation(point))
    }
}
