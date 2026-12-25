#version 300 es
out vec2 vView;
void main() {
    vec2 p = vec2(float((gl_VertexID & 1) << 1), float(gl_VertexID & 2));
    vView = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
