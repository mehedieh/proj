package com.mehedi.fndrcam.editor.gl

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import com.mehedi.fndrcam.Effects
import com.mehedi.fndrcam.editor.EditState
import com.mehedi.fndrcam.editor.Imaging
import com.mehedi.fndrcam.editor.P
import com.mehedi.fndrcam.editor.Spline
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * The develop shader: one GLSL ES 1.00 program that turns the source image + [EditState] into
 * the edited result. Used for the on-screen proxy (EditorGLView) and for tiled full-resolution
 * export (Exporter), so both always match. Must be used on a thread with a current GL context.
 *
 * Order: noise reduction → linear light (white balance, exposure with highlight roll-off,
 * halo-free highlights/shadows, contrast) → display space (whites/blacks, clarity / structure /
 * texture, dehaze, colour mixer, vibrance/saturation/hue, grading, B&W) → tone curve → LOOK (in
 * display sRGB/Rec.709, as LUTs expect) → sharpening, glow, halation, vignette, grain.
 */
class DevelopProgram {

    private var program = 0
    private val loc = HashMap<String, Int>()
    private var aPos = 0
    private var aUv = 0
    private val quadPos = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val quadUv = floatBuf(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    var srcTex = 0; private set
    var srcW = 0; private set
    var srcH = 0; private set
    private var guideS = 0
    private var guideL = 0
    private var curveTex = 0
    private var lutTex = 0
    private var noiseN = 0
    private var noiseL = 0
    private var curveKey: Any? = null
    private var localTex = 0
    private var localOn = false

    fun init() {
        program = Gl.program(VERT, FRAG)
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aUv = GLES20.glGetAttribLocation(program, "aUv")
        for (u in UNIFORMS) loc[u] = GLES20.glGetUniformLocation(program, u)
        GLES20.glUseProgram(program)
        // fixed texture units for every sampler (strict drivers dislike two samplers on one unit)
        listOf("uSrc" to 0, "uGuideS" to 1, "uGuideL" to 2, "uCurve" to 3, "uLut" to 4, "uNoiseN" to 5, "uNoiseL" to 6, "uLocal" to 7)
            .forEach { (n, u) -> GLES20.glUniform1i(loc.getValue(n), u) }
        noiseN = Gl.noiseTexture(GLES20.GL_NEAREST)
        noiseL = Gl.noiseTexture(GLES20.GL_LINEAR)
        curveTex = Gl.texture(GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)
        uploadCurve(Spline.bake(com.mehedi.fndrcam.editor.Curves()))
        localTex = Gl.texture(GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)
        setLocalMap(null, 0, 0)
    }

    /** Mask adjustment map (see MaskRaster), or null for none. 8 texture units in total: the GLES 2 minimum. */
    fun setLocalMap(px: IntArray?, w: Int, h: Int) {
        if (px == null || w <= 0 || h <= 0) {
            Gl.uploadRgba(localTex, intArrayOf(0x80808080.toInt()), 1, 1)
            localOn = false
        } else {
            Gl.uploadRgba(localTex, px, w, h)
            localOn = true
        }
    }

    fun release() {
        val t = intArrayOf(srcTex, guideS, guideL, curveTex, lutTex, noiseN, noiseL, localTex).filter { it != 0 }.toIntArray()
        if (t.isNotEmpty()) GLES20.glDeleteTextures(t.size, t, 0)
        if (program != 0) GLES20.glDeleteProgram(program)
        srcTex = 0; guideS = 0; guideL = 0; curveTex = 0; lutTex = 0; localTex = 0; program = 0
    }

    /** Source image (proxy or one export tile). */
    fun setSource(bmp: Bitmap) {
        if (srcTex == 0) srcTex = Gl.texture(GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        srcW = bmp.width; srcH = bmp.height
    }

    fun setGuides(g: Imaging.Guides) {
        if (guideS == 0) guideS = Gl.texture(GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)
        if (guideL == 0) guideL = Gl.texture(GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)
        Gl.uploadArgb(guideS, g.small, g.smallW, g.smallH)
        Gl.uploadArgb(guideL, g.large, g.largeW, g.largeH)
    }

    /** LUT image (512x512, 64^3 tiles) or null for none. */
    fun setLut(bmp: Bitmap?) {
        if (bmp == null) {
            if (lutTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(lutTex), 0); lutTex = 0 }
            return
        }
        if (lutTex == 0) lutTex = Gl.texture(GLES20.GL_LINEAR, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }

    val hasLut get() = lutTex != 0

    private fun uploadCurve(bytes: ByteArray) {
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buf.put(bytes); buf.rewind()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, curveTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 256, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
    }

    /**
     * Draws into the current viewport.
     * @param srcRect the part of the full image the source texture covers (x, y, w, h in 0..1)
     * @param outRect the part of the full image this draw produces
     * @param view    screen transform (scaleX, scaleY, offsetX, offsetY) in clip space; identity for FBOs
     */
    fun draw(
        s: EditState, fullW: Int, fullH: Int,
        srcRect: FloatArray, outRect: FloatArray, view: FloatArray,
        bypass: Boolean, clipOverlay: Boolean, seedX: Float, seedY: Float
    ) {
        if (s.curves != curveKey) { uploadCurve(Spline.bake(s.curves)); curveKey = s.curves }
        GLES20.glUseProgram(program)
        bind(0, srcTex); bind(1, guideS); bind(2, guideL); bind(3, curveTex); bind(4, lutTex); bind(5, noiseN); bind(6, noiseL); bind(7, localTex)

        fun n(p: P) = s[p] / 100f
        u4("uView", view[0], view[1], view[2], view[3])
        u4("uSrcRect", srcRect[0], srcRect[1], srcRect[2], srcRect[3])
        u4("uOutRect", outRect[0], outRect[1], outRect[2], outRect[3])
        u4("uLight", s[P.EXPOSURE], n(P.CONTRAST), n(P.HIGHLIGHTS), n(P.SHADOWS))
        u4("uLight2", n(P.WHITES), n(P.BLACKS), n(P.TEMP), n(P.TINT))
        u4("uColor", n(P.VIBRANCE), n(P.SATURATION), s[P.HUE] / 360f, s[P.BW])
        u4("uHslH0", n(P.H0), n(P.H1), n(P.H2), n(P.H3)); u4("uHslH1", n(P.H4), n(P.H5), n(P.H6), n(P.H7))
        u4("uHslS0", n(P.S0), n(P.S1), n(P.S2), n(P.S3)); u4("uHslS1", n(P.S4), n(P.S5), n(P.S6), n(P.S7))
        u4("uHslL0", n(P.L0), n(P.L1), n(P.L2), n(P.L3)); u4("uHslL1", n(P.L4), n(P.L5), n(P.L6), n(P.L7))
        u4("uGray0", n(P.G0), n(P.G1), n(P.G2), n(P.G3)); u4("uGray1", n(P.G4), n(P.G5), n(P.G6), n(P.G7))
        u4("uGrade1", s[P.GS_HUE] / 360f, n(P.GS_SAT), s[P.GM_HUE] / 360f, n(P.GM_SAT))
        u4("uGrade2", s[P.GH_HUE] / 360f, n(P.GH_SAT), n(P.G_BALANCE), n(P.G_BLEND))
        // sharpening radius is in full-resolution pixels; convert to source texels
        val texPerFull = srcW / max(1f, fullW * srcRect[2])
        val radius = max(0.75f, s[P.SHARP_RADIUS] * texPerFull)
        u4("uDetail", n(P.SHARP_AMOUNT), radius, n(P.SHARP_DETAIL), n(P.SHARP_MASK))
        u4("uNr", n(P.NR_LUMA), n(P.NR_COLOR), n(P.TEXTURE), n(P.CLARITY))
        u4("uFx", n(P.STRUCTURE), n(P.DEHAZE), n(P.GLOW), n(P.HALATION))
        val cell = max(1f, (1f + n(P.GRAIN_SIZE) * 3f) * min(fullW, fullH) / 1000f)
        u4("uGrain", n(P.GRAIN), cell, n(P.GRAIN_ROUGH), n(P.VIGNETTE))
        val hasLook = lutTex != 0 && s.lookId != null
        u4("uLook", if (hasLook) n(P.LOOK_AMOUNT) else 0f, if (hasLook) 1f else 0f, if (bypass) 1f else 0f, if (clipOverlay) 1f else 0f)
        GLES20.glUniform2f(loc.getValue("uFull"), fullW.toFloat(), fullH.toFloat())
        GLES20.glUniform2f(loc.getValue("uSrcTexel"), 1f / max(1, srcW), 1f / max(1, srcH))
        GLES20.glUniform2f(loc.getValue("uSeed"), seedX, seedY)
        u4("uLocalOn", if (localOn) 1f else 0f, 0f, 0f, 0f)

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quadPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, quadUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun bind(unit: Int, tex: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
    }

    private fun u4(n: String, a: Float, b: Float, c: Float, d: Float) = GLES20.glUniform4f(loc.getValue(n), a, b, c, d)

    companion object {
        private val UNIFORMS = listOf(
            "uSrc", "uGuideS", "uGuideL", "uCurve", "uLut", "uNoiseN", "uNoiseL",
            "uView", "uSrcRect", "uOutRect", "uLight", "uLight2", "uColor",
            "uHslH0", "uHslH1", "uHslS0", "uHslS1", "uHslL0", "uHslL1", "uGray0", "uGray1",
            "uGrade1", "uGrade2", "uDetail", "uNr", "uFx", "uGrain", "uLook", "uFull", "uSrcTexel", "uSeed", "uLocal", "uLocalOn"
        )

        private fun floatBuf(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

        private const val VERT = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            uniform vec4 uView;
            uniform vec4 uOutRect;
            varying vec2 vGlobal;
            void main() {
                gl_Position = vec4(aPos * uView.xy + uView.zw, 0.0, 1.0);
                // image rows run top to bottom; GL's y runs bottom to top
                vGlobal = uOutRect.xy + vec2(aUv.x, 1.0 - aUv.y) * uOutRect.zw;
            }
        """

        private const val FRAG = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vGlobal;
            uniform sampler2D uSrc;
            uniform sampler2D uGuideS;
            uniform sampler2D uGuideL;
            uniform sampler2D uCurve;
            uniform sampler2D uLut;
            uniform sampler2D uNoiseN;
            uniform sampler2D uNoiseL;
            uniform sampler2D uLocal;   // mask map: r exposure, g saturation, b temperature, a contrast
            uniform vec4 uLocalOn;
            uniform vec4 uSrcRect;
            uniform vec4 uLight;   // exposure EV, contrast, highlights, shadows
            uniform vec4 uLight2;  // whites, blacks, temperature, tint
            uniform vec4 uColor;   // vibrance, saturation, hue (turns), b&w flag
            uniform vec4 uHslH0; uniform vec4 uHslH1;
            uniform vec4 uHslS0; uniform vec4 uHslS1;
            uniform vec4 uHslL0; uniform vec4 uHslL1;
            uniform vec4 uGray0; uniform vec4 uGray1;
            uniform vec4 uGrade1;  // shadow hue, shadow sat, mid hue, mid sat
            uniform vec4 uGrade2;  // high hue, high sat, balance, blending
            uniform vec4 uDetail;  // sharpen amount, radius (texels), detail, masking
            uniform vec4 uNr;      // nr luma, nr color, texture, clarity
            uniform vec4 uFx;      // structure, dehaze, glow, halation
            uniform vec4 uGrain;   // amount, cell px, roughness, vignette
            uniform vec4 uLook;    // amount (0..1.2), has lut, bypass, clipping overlay
            uniform vec2 uFull;
            uniform vec2 uSrcTexel;
            uniform vec2 uSeed;

            float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
            vec3 toLin(vec3 c) { return pow(max(c, 0.0), vec3(2.2)); }
            vec3 toSrgb(vec3 c) { return pow(max(c, 0.0), vec3(1.0 / 2.2)); }
            vec3 screen(vec3 a, vec3 b) { return vec3(1.0) - (vec3(1.0) - a) * (vec3(1.0) - b); }

            vec3 rgb2hsv(vec3 c) {
                vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
                vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
                vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
                float d = q.x - min(q.w, q.y);
                float e = 1.0e-6;
                return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
            }
            vec3 hsv2rgb(vec3 c) {
                vec3 p = abs(fract(c.xxx + vec3(1.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
                return c.z * mix(vec3(1.0), clamp(p - 1.0, 0.0, 1.0), c.y);
            }
            float band(float h, float c) {
                float d = abs(fract(h - c + 0.5) - 0.5);
                return clamp(1.0 - d / 0.085, 0.0, 1.0);
            }
            vec3 applyLut(vec3 color) {
                float blueColor = color.b * 63.0;
                vec2 q1; q1.y = floor(floor(blueColor) / 8.0); q1.x = floor(blueColor) - q1.y * 8.0;
                vec2 q2; q2.y = floor(ceil(blueColor) / 8.0);  q2.x = ceil(blueColor) - q2.y * 8.0;
                vec2 t1 = vec2(q1.x * 0.125 + 0.5 / 512.0 + (0.125 - 1.0 / 512.0) * color.r,
                               q1.y * 0.125 + 0.5 / 512.0 + (0.125 - 1.0 / 512.0) * color.g);
                vec2 t2 = vec2(q2.x * 0.125 + 0.5 / 512.0 + (0.125 - 1.0 / 512.0) * color.r,
                               q2.y * 0.125 + 0.5 / 512.0 + (0.125 - 1.0 / 512.0) * color.g);
                return mix(texture2D(uLut, t1).rgb, texture2D(uLut, t2).rgb, fract(blueColor));
            }
            vec3 shoulder(vec3 x) {
                return mix(x, vec3(0.8) + 0.2 * (vec3(1.0) - exp(-(x - vec3(0.8)) / 0.2)), step(vec3(0.8), x));
            }

            void main() {
                vec2 suv = (vGlobal - uSrcRect.xy) / uSrcRect.zw;
                vec3 s = texture2D(uSrc, suv).rgb;
                if (uLook.z > 0.5) { gl_FragColor = vec4(s, 1.0); return; }

                vec3 gS = texture2D(uGuideS, vGlobal).rgb;  // small blur of the original (display)
                vec3 gL = texture2D(uGuideL, vGlobal).rgb;  // r: large-blur luma, g: dark channel, b: brightness
                float ls = luma(s);
                float lgs = luma(gS);

                // noise reduction: edge-aware luminance smoothing + chroma blur
                if (uNr.x > 0.001) {
                    float w = exp(-pow((ls - lgs) * 10.0, 2.0));
                    s += vec3((lgs - ls) * uNr.x * w);
                }
                if (uNr.y > 0.001) {
                    float l = luma(s);
                    s = vec3(l) + mix(s - vec3(l), gS - vec3(lgs), uNr.y);
                }

                // ---- linear light ----
                vec3 c = toLin(s);
                c *= vec3(1.0 + 0.3 * uLight2.z, 1.0 - 0.2 * uLight2.w, 1.0 - 0.3 * uLight2.z);
                c *= exp2(uLight.x);
                if (uLight.x > 0.0) c = mix(c, shoulder(c), clamp(uLight.x, 0.0, 1.0));
                // highlights / shadows from the blurred guide: no halos at edges
                float mS = 1.0 - smoothstep(0.0, 0.55, gL.r);
                float mH = smoothstep(0.45, 1.0, gL.r);
                c *= exp2(uLight.w * 1.6 * mS + uLight.z * 1.2 * mH);
                // contrast around mid grey, on luminance so hues hold
                float L = luma(c);
                float Lc = 0.18 * pow(max(L, 1.0e-5) / 0.18, 1.0 + uLight.y * 0.5);
                c *= Lc / max(L, 1.0e-5);

                // local adjustments from masks (linear light, like the global sliders)
                if (uLocalOn.x > 0.5) {
                    vec4 lm = (texture2D(uLocal, vGlobal) * 255.0 - 128.0) / 127.0;
                    c *= vec3(1.0 + 0.3 * lm.b, 1.0, 1.0 - 0.3 * lm.b);
                    c *= exp2(lm.r * 4.0);
                    float L2 = luma(c);
                    float Lc2 = 0.18 * pow(max(L2, 1.0e-5) / 0.18, 1.0 + lm.a * 0.6);
                    c *= Lc2 / max(L2, 1.0e-5);
                    float L3 = luma(c);
                    c = vec3(L3) + (c - vec3(L3)) * max(0.0, 1.0 + lm.g);
                }

                // ---- display space ----
                vec3 d = toSrgb(c);
                float b0 = -uLight2.y * 0.08;
                float w1 = 1.0 - uLight2.x * 0.12;
                d = (d - vec3(b0)) / max(w1 - b0, 0.05);

                float Ld = clamp(luma(d), 0.0, 1.0);
                float mid = 1.0 - abs(2.0 * Ld - 1.0);
                d += vec3((ls - gL.r) * uNr.w * 0.7 * mid);   // clarity: large-scale local contrast
                d += vec3((lgs - gL.r) * uFx.x * 0.8);        // structure: medium scale
                d += vec3((ls - lgs) * uNr.z * 1.2);          // texture: fine detail

                if (uFx.y > 0.0) {
                    float hz = gL.g * uFx.y * 0.75;
                    d = (d - vec3(hz * 0.9)) / max(1.0 - hz, 0.25);
                } else if (uFx.y < 0.0) {
                    d = mix(d, vec3(0.78), -uFx.y * 0.35);
                }

                // colour: 8-band mixer, vibrance, saturation, hue
                vec3 hsv = rgb2hsv(clamp(d, 0.0, 1.0));
                float h = hsv.x;
                vec4 w0 = vec4(band(h, 0.0), band(h, 0.0833), band(h, 0.1667), band(h, 0.3333));
                vec4 w4 = vec4(band(h, 0.5), band(h, 0.625), band(h, 0.75), band(h, 0.875));
                float dh = dot(w0, uHslH0) + dot(w4, uHslH1);
                float ds = dot(w0, uHslS0) + dot(w4, uHslS1);
                float dl = dot(w0, uHslL0) + dot(w4, uHslL1);
                hsv.x = fract(hsv.x + dh * 0.0833 + uColor.z);
                hsv.y = clamp(hsv.y * (1.0 + ds), 0.0, 1.0);
                hsv.z = hsv.z * (1.0 + dl * 0.5 * hsv.y);
                hsv.y = clamp(hsv.y + uColor.x * (1.0 - hsv.y) * hsv.y * 1.5, 0.0, 1.0);
                hsv.y = clamp(hsv.y * (1.0 + uColor.y), 0.0, 1.0);
                vec3 graySat = vec3(hsv.y);
                d = hsv2rgb(hsv);

                // colour grading: shadows / midtones / highlights tints
                float Lg = clamp(luma(d), 0.0, 1.0);
                float bal = uGrade2.z * 0.25;
                float soft = 0.15 + uGrade2.w * 0.35;
                float wS = 1.0 - smoothstep(0.0, 0.5 + bal + soft, Lg);
                float wH = smoothstep(0.5 + bal - soft, 1.0, Lg);
                float wM = clamp(1.0 - wS - wH, 0.0, 1.0);
                d += (hsv2rgb(vec3(uGrade1.x, 1.0, 1.0)) - vec3(0.5)) * uGrade1.y * 0.25 * wS;
                d += (hsv2rgb(vec3(uGrade1.z, 1.0, 1.0)) - vec3(0.5)) * uGrade1.w * 0.25 * wM;
                d += (hsv2rgb(vec3(uGrade2.x, 1.0, 1.0)) - vec3(0.5)) * uGrade2.y * 0.25 * wH;

                // black & white with a gray mixer
                if (uColor.w > 0.5) {
                    float g = luma(d);
                    g += (dot(w0, uGray0) + dot(w4, uGray1)) * 0.5 * graySat.x * g;
                    d = vec3(g);
                }

                // tone curve
                d = clamp(d, 0.0, 1.0);
                d = vec3(texture2D(uCurve, vec2(d.r, 0.5)).r, texture2D(uCurve, vec2(d.g, 0.5)).g, texture2D(uCurve, vec2(d.b, 0.5)).b);

                // look: in display space (sRGB/Rec.709 in and out), before grain and sharpening
                if (uLook.y > 0.5) {
                    vec3 lt = applyLut(clamp(d, 0.0, 1.0));
                    d = d + (lt - d) * uLook.x;
                }

                // sharpening: unsharp mask from the source, masked by edge strength
                if (uDetail.x > 0.001) {
                    vec2 o = uSrcTexel * uDetail.y;
                    float nb = (luma(texture2D(uSrc, suv + vec2(o.x, 0.0)).rgb) + luma(texture2D(uSrc, suv - vec2(o.x, 0.0)).rgb)
                              + luma(texture2D(uSrc, suv + vec2(0.0, o.y)).rgb) + luma(texture2D(uSrc, suv - vec2(0.0, o.y)).rgb)) * 0.25;
                    float hp = ls - nb;
                    float edge = smoothstep(uDetail.w * 0.06, uDetail.w * 0.06 + 0.02, abs(ls - lgs) + 0.0001);
                    float m = mix(1.0, edge, step(0.001, uDetail.w));
                    hp *= mix(0.6, 1.6, uDetail.z);
                    d += vec3(hp * uDetail.x * 1.6 * m);
                }

                // glow and halation from the blurred brightness
                if (uFx.z > 0.001) d = screen(clamp(d, 0.0, 1.0), d * smoothstep(0.55, 1.0, gL.b) * uFx.z * 0.6);
                if (uFx.w > 0.001) d = screen(clamp(d, 0.0, 1.0), vec3(1.0, 0.35, 0.15) * smoothstep(0.7, 1.0, gL.b) * uFx.w * 0.6);

                // vignette: negative darkens, positive lightens
                if (abs(uGrain.w) > 0.001) {
                    vec2 q = (vGlobal - 0.5) * 2.0;
                    float dv = smoothstep(0.35, 1.0, length(q) / 1.4142);
                    d = uGrain.w < 0.0 ? d * (1.0 + uGrain.w * 0.7 * dv) : mix(d, vec3(1.0), uGrain.w * 0.5 * dv);
                }

                // grain: deterministic noise in full-resolution pixels
                if (uGrain.x > 0.001) {
                    vec2 p = vGlobal * uFull / uGrain.y + uSeed;
                    float ns = texture2D(uNoiseN, p / 256.0).r * 2.0 - 1.0;
                    float nl = texture2D(uNoiseL, p / 256.0).r * 2.0 - 1.0;
                    float n = mix(nl, ns, uGrain.z);
                    float lg = clamp(luma(d), 0.0, 1.0);
                    d += vec3(n * uGrain.x * 0.14 * (0.35 + 0.65 * (1.0 - abs(2.0 * lg - 1.0))));
                }

                d = clamp(d, 0.0, 1.0);
                if (uLook.w > 0.5) {
                    if (max(d.r, max(d.g, d.b)) >= 0.996) d = vec3(1.0, 0.23, 0.19);
                    else if (min(d.r, min(d.g, d.b)) <= 0.004) d = vec3(0.23, 0.51, 0.96);
                }
                gl_FragColor = vec4(d, 1.0);
            }
        """
    }
}

/** Small GL helpers shared by the preview and the exporter. */
object Gl {
    fun program(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v); GLES20.glAttachShader(p, f); GLES20.glLinkProgram(p)
        val st = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, st, 0)
        if (st[0] == 0) { val l = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw RuntimeException("link: $l") }
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
        val st = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, st, 0)
        if (st[0] == 0) { val l = GLES20.glGetShaderInfoLog(s); GLES20.glDeleteShader(s); throw RuntimeException("compile: $l") }
        return s
    }

    fun texture(filter: Int, wrap: Int): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap)
        return t[0]
    }

    fun noiseTexture(filter: Int): Int {
        val t = texture(filter, GLES20.GL_REPEAT)
        val n = Effects.NOISE_SIZE
        val buf = ByteBuffer.allocateDirect(n * n).order(ByteOrder.nativeOrder())
        buf.put(Effects.NOISE); buf.rewind()
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, n, n, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buf)
        return t
    }

    fun uploadArgb(tex: Int, px: IntArray, w: Int, h: Int) {
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (c in px) {
            buf.put(((c shr 16) and 255).toByte()); buf.put(((c shr 8) and 255).toByte())
            buf.put((c and 255).toByte()); buf.put(255.toByte())
        }
        buf.rewind()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
    }

    /** Uploads ARGB ints keeping their alpha (data textures, not pictures: no premultiplying). */
    fun uploadRgba(tex: Int, px: IntArray, w: Int, h: Int) {
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (c in px) {
            buf.put(((c shr 16) and 255).toByte()); buf.put(((c shr 8) and 255).toByte())
            buf.put((c and 255).toByte()); buf.put(((c ushr 24) and 255).toByte())
        }
        buf.rewind()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
    }

    /** RGBA8 render target. Returns (fbo, texture) or null if the driver refuses. */
    fun target(w: Int, h: Int): IntArray? {
        val tex = texture(GLES20.GL_NEAREST, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        val f = IntArray(1)
        GLES20.glGenFramebuffers(1, f, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        if (!ok) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDeleteFramebuffers(1, f, 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return null
        }
        return intArrayOf(f[0], tex)
    }

    fun deleteTarget(t: IntArray) {
        GLES20.glDeleteFramebuffers(1, intArrayOf(t[0]), 0)
        GLES20.glDeleteTextures(1, intArrayOf(t[1]), 0)
    }
}
