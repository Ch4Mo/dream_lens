// Recale les contours de la carte de profondeur (grossière) sur ceux de l'image : chaque pixel
// reprend la profondeur des voisins dont la couleur lui ressemble (suréchantillonnage bilatéral).
uniform float uDepthMax;    // plus grande disparité relative de la carte
uniform float uPixelLod;    // niveau de mipmap de l'image à la résolution de ce tampon

in vec2 vView;              // ici, directement les coordonnées de l'image
out vec4 outColor;

void main() {
    vec3 color = sqrt(textureLod(uFrame, vView, uPixelLod).rgb);
    float sum = 0.0;
    float total = 0.0;
    for (int y = -3; y <= 3; y++) {
        for (int x = -3; x <= 3; x++) {
            vec2 at = vView + vec2(x, y) * 1.5 / 256.0;
            vec3 difference = sqrt(textureLod(uFrame, at, uPixelLod + 1.0).rgb) - color;
            float weight = exp(-dot(difference, difference) * 40.0 - float(x * x + y * y) / 8.0) + 1e-5;
            float depth = texture(uDepth, at).r;
            // En cas de doute on penche vers le premier plan : un liseré du sujet pris pour du fond
            // serait étalé en halo sur tout le flou.
            weight *= 0.15 + depth / uDepthMax;
            sum += depth * weight;
            total += weight;
        }
    }
    float dilated = texture(uDepth, vView).g;
    outColor = vec4(sum / total / uDepthMax, dilated / uDepthMax, 0.0, 1.0);
}
