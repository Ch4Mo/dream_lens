uniform int uMode;             // 0 : viseur, 1 : rendu photo
uniform sampler2D uBlur;       // rendu flou (mode photo)
uniform bool uBlurReady;
uniform float uVignette;
uniform bool uMonochrome;
uniform vec4 uPatch;           // tache du télémètre : centre (xy) et demi-côtés (zw), en coordonnées vue
uniform float uRangefinderK;   // décalage (fraction de l'image caméra) par dioptrie d'écart

in vec2 vView;
out vec4 outColor;

vec3 display(vec2 source) {
    return pow(texture(uFrame, source).rgb, vec3(1.0 / 2.2));
}

void main() {
    vec2 source = toSource(vView);
    if (outside(source)) {
        outColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    vec3 color = display(source);

    if (uMode == 1) {
        if (uBlurReady) {
            vec4 blurred = texture(uBlur, vView);
            color = mix(color, blurred.rgb, smoothstep(0.6, 1.8, blurred.a * 64.0));
        }
        vec2 p = (vView - 0.5) * 2.0;
        float r2 = dot(p, p) * 0.5;  // 1 dans les coins
        color *= pow(1.0 - uVignette * r2 * r2, 1.0 / 2.2);
    } else {
        vec2 d = abs(vView - uPatch.xy);
        if (d.x < uPatch.z && d.y < uPatch.w) {
            float disparity = texture(uDepth, source).r * uDepthScale;
            vec2 ghost = source + vec2(uRangefinderK * (disparity - uFocus), 0.0);
            color = mix(color, display(ghost), 0.5) * vec3(1.12, 1.02, 0.72);
        }
    }

    if (uMonochrome) color = vec3(dot(color, vec3(0.299, 0.587, 0.114)));
    outColor = vec4(color, 1.0);
}
