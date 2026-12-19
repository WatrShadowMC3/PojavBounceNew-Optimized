/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */
package net.ccbluex.liquidbounce.utils.render

import net.ccbluex.liquidbounce.features.module.modules.combat.aimbot.ModuleProjectileAimbot
import net.ccbluex.liquidbounce.features.module.modules.render.debug.debugParameter
import net.ccbluex.liquidbounce.render.engine.type.Rect
import net.ccbluex.liquidbounce.render.engine.type.Vec3f
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.math.vertices
import net.ccbluex.liquidbounce.utils.math.geometry.Line
import net.ccbluex.liquidbounce.utils.math.toVec3d
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Matrix4fc
import org.joml.Vector2f
import org.joml.Vector3f
import org.joml.Vector4f
import java.text.NumberFormat

/**
 * This util should only be called from main thread
 */
object WorldToScreen {

    private val projModelViewMatrix = Matrix4f()
    private var cachedCameraPos: Vec3 = Vec3.ZERO

    private val cacheMat4f = Matrix4f()
    private val cacheVec2f = Vector2f()
    private val cacheVec3f = Vector3f()
    private val cacheVec4f = Vector4f()

    @JvmStatic
    fun setMatrices(projectionMatrix: Matrix4fc, modelViewMatrix: Matrix4fc, cameraPos: Vec3) {
        this.projModelViewMatrix.set(projectionMatrix).mul(modelViewMatrix)
        this.cachedCameraPos = cameraPos
    }

    /**
     * @see GameRenderer.projectPointToScreen
     */
    @JvmStatic
    @JvmOverloads
    fun calculateScreenPos(
        pos: Vec3,
        cameraPos: Vec3 = this.cachedCameraPos,
    ): Vec3f? {
        val transformedPos = cacheVec4f.set(
            (pos.x - cameraPos.x).toFloat(),
            (pos.y - cameraPos.y).toFloat(),
            (pos.z - cameraPos.z).toFloat(),
            1.0F
        ).mul(this.projModelViewMatrix)

        if (!transformedPos.x.isFinite() || !transformedPos.y.isFinite() ||
            !transformedPos.z.isFinite() || !transformedPos.w.isFinite() ||
            transformedPos.w <= 0.0F
        ) {
            return null
        }

        val ndc = transformedPos.div(transformedPos.w)

        val scaleFactor = mc.window.guiScale
        val guiScaleMul = 0.5f / scaleFactor.toFloat()

        val screenPos = cacheVec3f.set(ndc)
            .mul(1.0F, -1.0F, 1.0F).add(1.0F, 1.0F, 0.0F)
            .mul(
                guiScaleMul * mc.gameRenderer.mainRenderTarget().width,
                guiScaleMul * mc.gameRenderer.mainRenderTarget().height,
                1.0F,
            )

        return Vec3f(screenPos)
    }

    /**
     * Offset from the screen center towards [pos], in GUI pixels, y down.
     *
     * Unlike [calculateScreenPos] this stays valid for positions behind the camera. The perspective divide flips x
     * and y once `w` turns negative, so that flip is negated back here, which keeps the direction continuous while
     * the target crosses the view plane.
     */
    @JvmStatic
    @JvmOverloads
    fun calculateScreenOffset(pos: Vec3, cameraPos: Vec3 = this.cachedCameraPos): Vector2f? {
        val transformedPos = cacheVec4f.set(
            (pos.x - cameraPos.x).toFloat(),
            (pos.y - cameraPos.y).toFloat(),
            (pos.z - cameraPos.z).toFloat(),
            1.0F
        ).mul(this.projModelViewMatrix)

        if (!transformedPos.x.isFinite() || !transformedPos.y.isFinite() ||
            !transformedPos.w.isFinite() || transformedPos.w == 0.0F
        ) {
            return null
        }

        val sign = if (transformedPos.w < 0.0F) -1.0F else 1.0F

        val scaleFactor = mc.window.guiScale
        val guiScaleMul = 0.5f / scaleFactor.toFloat()

        val offset = cacheVec2f.set(
            transformedPos.x / transformedPos.w * sign * guiScaleMul * mc.gameRenderer.mainRenderTarget().width,
            -transformedPos.y / transformedPos.w * sign * guiScaleMul * mc.gameRenderer.mainRenderTarget().height,
        )

        return Vector2f(offset)
    }

    @JvmStatic
    @JvmOverloads
    fun calculateMouseRay(posOnScreen: Vec2, cameraPos: Vec3 = this.cachedCameraPos): Line {
        val screenVec = cacheVec3f.set(posOnScreen.x, posOnScreen.y, 1.0F)

        val scaleFactor = mc.window.guiScale
        val guiScaleMul = 0.5f / scaleFactor.toFloat()

        val transformedPos = screenVec.mul(
            1.0F / (guiScaleMul * mc.gameRenderer.mainRenderTarget().width),
            1.0F / (guiScaleMul * mc.gameRenderer.mainRenderTarget().height),
            1.0F
        ).sub(1.0F, 1.0F, 0.0F).mul(1.0F, -1.0F, 1.0F)

        val relativePos = cacheVec3f.set(transformedPos)
            .mulProject(this.projModelViewMatrix.invert(cacheMat4f))

        ModuleProjectileAimbot.debugParameter("s2w") {
            relativePos.toString(NumberFormat.getInstance())
        }

        return Line(cameraPos, relativePos.toVec3d())
    }

    /**
     * Projects the 8 corners of [box] and returns the screen-space bounding rectangle.
     *
     * Performance note: this is called once per ESP target per frame, so it avoids
     * the allocations of [AABB.vertices] and per-corner [Vec3f] objects by projecting
     * the corners inline with a single reusable vector.
     */
    @JvmStatic
    @JvmOverloads
    fun calculateScreenRect(box: AABB, cameraPos: Vec3 = this.cachedCameraPos): Rect? {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        val m = this.projModelViewMatrix
        val scaleFactor = mc.window.guiScale
        val guiScaleMul = 0.5f / scaleFactor.toFloat()
        val target = mc.gameRenderer.mainRenderTarget()
        val sxMul = guiScaleMul * target.width
        val syMul = guiScaleMul * target.height

        // Project a single corner and update bounds; returns false if the corner is invalid (behind camera).
        fun project(x: Double, y: Double, z: Double): Boolean {
            val v = cacheVec4f.set(
                (x - cameraPos.x).toFloat(),
                (y - cameraPos.y).toFloat(),
                (z - cameraPos.z).toFloat(),
                1.0F
            ).mul(m)

            if (!v.x.isFinite() || !v.y.isFinite() || !v.z.isFinite() || !v.w.isFinite() || v.w <= 0.0F) {
                return false
            }

            val invW = 1.0f / v.w
            val sx = ((v.x / v.w) + 1.0f) * sxMul
            val sy = ((-v.y / v.w) + 1.0f) * syMul

            if (minX > sx) minX = sx
            if (minY > sy) minY = sy
            if (maxX < sx) maxX = sx
            if (maxY < sy) maxY = sy
            return true
        }

        project(box.minX, box.minY, box.minZ)
        project(box.minX, box.minY, box.maxZ)
        project(box.minX, box.maxY, box.minZ)
        project(box.minX, box.maxY, box.maxZ)
        project(box.maxX, box.minY, box.minZ)
        project(box.maxX, box.minY, box.maxZ)
        project(box.maxX, box.maxY, box.minZ)
        project(box.maxX, box.maxY, box.maxZ)

        if (maxX <= minX || maxY <= minY) return null
        return Rect(minX, minY, maxX, maxY)
    }

}
