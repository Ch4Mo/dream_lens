uniform sampler2D uFrame;   // image de la caméra (sRGB, avec mipmaps), ligne 0 en haut
uniform sampler2D uDepth;   // R : disparité relative, G : la même, dilatée
uniform vec2 uCrop;         // portion de l'image caméra couverte par la vue
uniform float uDepthScale;  // disparité relative -> dioptries
uniform float uFocus;       // mise au point, en dioptries

vec2 toSource(vec2 view) {
    return vec2(0.5 + (view.x - 0.5) * uCrop.x, 0.5 - (view.y - 0.5) * uCrop.y);
}

bool outside(vec2 source) {
    return source.x < 0.0 || source.x > 1.0 || source.y < 0.0 || source.y > 1.0;
}
