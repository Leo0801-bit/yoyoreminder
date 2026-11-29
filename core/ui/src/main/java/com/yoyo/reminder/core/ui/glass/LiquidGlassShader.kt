package com.yoyo.reminder.core.ui.glass

/**
 * AGSL (API 33+), inlined as a string: no shader build plugin (W9-01a §5.6).
 *  1. rounded-rect SDF → distance to the edge   2. SDF gradient → normal
 *  3. edge falloff weighted displacement → lens  4. normal · light → upper-left specular
 */
internal const val AGSL_LIQUID_GLASS: String = """
uniform shader uBackdrop;
uniform float2  uSize;
uniform float2  uBackdropOffset;
uniform float   uCornerRadius;
uniform float   uBand;
uniform float   uRefraction;
uniform float   uSpecular;
uniform float   uChroma;
uniform float   uMotion;
uniform float4  uTint;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 coord) {
    float2 h = uSize * 0.5;
    float2 p = coord - h;
    float2 b = h - 1.0;
    float  d = sdRoundRect(p, b, uCornerRadius);

    float t       = clamp(-d / max(uBand, 0.001), 0.0, 1.0);
    float falloff = pow(1.0 - t, 2.2);

    float  e = 1.0;
    float2 n = normalize(float2(
        sdRoundRect(p + float2(e, 0.0), b, uCornerRadius) - d,
        sdRoundRect(p + float2(0.0, e), b, uCornerRadius) - d) + float2(1e-6));

    float  wobble = uMotion * 0.35;
    float2 nN     = normalize(n + float2(sin(coord.y * 0.05) * wobble,
                                         cos(coord.x * 0.05) * wobble) + float2(1e-6));

    float2 uv = coord + uBackdropOffset + nN * uRefraction * falloff;
    half4  c  = uBackdrop.eval(uv);

    float2 ch = nN * uRefraction * uChroma;
    c.r = uBackdrop.eval(uv - ch).r;
    c.b = uBackdrop.eval(uv + ch).b;

    float spec = pow(saturate(dot(nN, normalize(float2(-0.55, -0.85)))), 3.0);
    c.rgb += half3(half(spec * falloff * uSpecular));
    c.rgb  = mix(c.rgb, half3(uTint.rgb), half(uTint.a));

    return half4(c.rgb, 1.0);
}
"""
