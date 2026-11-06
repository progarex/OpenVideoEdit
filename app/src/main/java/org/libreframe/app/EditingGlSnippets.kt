package org.libreframe.app

/** The existing linear F19 and premultiplied-sRGB ink recipes, shared without changing their order. */
internal object EditingGlSnippets {
    const val VISUAL_ADJUST = """
        vec3 adjustVisual(vec3 original, vec3 adjust) {
            vec3 adjusted = vec3(0.18) + adjust.y * (original * exp2(adjust.x) - vec3(0.18));
            float luma = dot(adjusted, vec3(0.2126, 0.7152, 0.0722));
            return clamp(vec3(luma) + adjust.z * (adjusted - vec3(luma)), 0.0, 1.0);
        }
    """

    const val PREMULTIPLIED_SRGB_INK = """
        vec3 linearInk(vec4 ink) {
            vec3 srgb = ink.a > 0.0 ? clamp(ink.rgb / ink.a, 0.0, 1.0) : vec3(0.0);
            return mix(srgb / 12.92, pow((srgb + 0.055) / 1.055, vec3(2.4)),
                step(vec3(0.04045), srgb));
        }
    """

    const val GRAPHIC_OVER = """
        vec3 over(vec3 background, sampler2D image, vec4 box, float rotation, float opacity) {
            vec2 p = (vec2(vUv.x, 1.0-vUv.y) - box.xy) / box.zw + 0.5;
            if (opacity <= 0.0 || p.x < 0.0 || p.y < 0.0 || p.x >= 1.0 || p.y >= 1.0) return background;
            vec2 uv = p;
            if (rotation > 2.5) uv = vec2(1.0-p.y, p.x);
            else if (rotation > 1.5) uv = vec2(1.0-p.x, 1.0-p.y);
            else if (rotation > 0.5) uv = vec2(p.y, 1.0-p.x);
            vec4 ink = texture2D(image, uv);
            vec3 linear = linearInk(ink);
            float alpha = ink.a * opacity;
            return background * (1.0-alpha) + linear * alpha;
        }
    """

    // Some GLES external-image compilers cannot resolve opaque OES sampler function arguments.
    fun dissolveSource(suffix: String): String {
        require(suffix == "A" || suffix == "B")
        return sourceSnippet(suffix)
    }

    fun layeredVideoOverlaySource(): String = sourceSnippet("C")

    private fun sourceSnippet(suffix: String): String {
        return """
            vec3 sourcePixel$suffix(vec2 source) {
                source = clamp(source, vec2(0.5), vec2(1279.5, 719.5));
                vec2 uv = vec2(source.x / 1280.0, 1.0 - source.y / 720.0);
                vec3 e = texture2D(uSource$suffix, (uMatrix$suffix * vec4(uv, 0.0, 1.0)).xy).rgb;
                return vec3(inverse709(e.r), inverse709(e.g), inverse709(e.b));
            }
            vec3 visual$suffix() {
                vec2 source = (uInverse$suffix * vec3(vec2(vUv.x, 1.0-vUv.y) * vec2(1280.0, 720.0), 1.0)).xy;
                if (source.x < uCrop$suffix.x || source.y < uCrop$suffix.y || source.x >= uCrop$suffix.z || source.y >= uCrop$suffix.w)
                    return uBackground;
                source = clamp(source, uCrop$suffix.xy + vec2(0.5), uCrop$suffix.zw - vec2(0.5));
                vec2 base = floor(source - vec2(0.5)) + vec2(0.5);
                vec2 fraction = fract(source - vec2(0.5));
                vec3 top = mix(sourcePixel$suffix(base),
                    sourcePixel$suffix(base + vec2(1.0, 0.0)), fraction.x);
                vec3 bottom = mix(sourcePixel$suffix(base + vec2(0.0, 1.0)),
                    sourcePixel$suffix(base + vec2(1.0, 1.0)), fraction.x);
                return adjustVisual(mix(top, bottom, fraction.y), uAdjust$suffix);
            }
        """
    }
}
