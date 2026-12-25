uniform vec2 uSize;        // taille de ce tampon, en pixels
uniform float uRadiusK;    // rayon de flou en pixels par dioptrie d'écart
uniform float uMaxRadius;
uniform float uCatEye;     // vignetage mécanique : disques en « œil de chat » près des bords
uniform float uTexelsPerPixel;

in vec2 vView;
out vec4 outColor;

const int SAMPLES = 80;
const float GOLDEN_ANGLE = 2.39996323;

float radiusFor(float disparity) {
    return min(uRadiusK * abs(disparity - uFocus), uMaxRadius);
}

void main() {
    vec2 source = toSource(vView);
    vec2 depth = texture(uDepth, source).rg * uDepthScale;
    float centerDisparity = depth.r;
    float centerRadius = radiusFor(centerDisparity);
    // Un objet plus proche situé à côté peut déborder sur ce pixel.
    float nearRadius = depth.g > centerDisparity + 0.02 ? radiusFor(depth.g) : 0.0;
    float reach = max(centerRadius, nearRadius);

    float spacing = reach * sqrt(3.14159265 / float(SAMPLES));
    // Un niveau de mipmap trop grossier mêle le sujet au fond et crée un halo autour de lui.
    float lod = max(0.0, log2(max(spacing * uTexelsPerPixel, 1.0)) - 1.5);
    vec3 color = textureLod(uFrame, source, 0.0).rgb;
    float total = 1.0;
    float radiusSum = centerRadius;

    vec2 fromCenter = (vView - 0.5) * uSize / (0.5 * length(uSize));
    float spin = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) * 6.2831853;

    if (reach > 0.5) {
        for (int i = 0; i < SAMPLES; i++) {
            float radius = reach * sqrt((float(i) + 0.5) / float(SAMPLES));
            float angle = float(i) * GOLDEN_ANGLE + spin;
            vec2 direction = vec2(cos(angle), sin(angle));
            if (length(direction * (radius / reach) + fromCenter * uCatEye) > 1.0) continue;

            vec2 at = toSource(vView + direction * radius / uSize);
            float disparity = texture(uDepth, at).r * uDepthScale;
            float sampleRadius = radiusFor(disparity);
            // L'arrière-plan ne bave pas sur un premier plan net.
            if (disparity < centerDisparity) sampleRadius = min(sampleRadius, centerRadius * 2.0);
            float weight = smoothstep(radius - 1.0, radius + 1.0, sampleRadius);
            color += mix(color / total, textureLod(uFrame, at, lod).rgb, weight);
            radiusSum += mix(radiusSum / total, sampleRadius, weight);
            total += 1.0;
        }
    }
    outColor = vec4(pow(color / total, vec3(1.0 / 2.2)), clamp(radiusSum / total / 64.0, 0.0, 1.0));
}
