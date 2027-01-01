#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
// Khung hình máy ảnh -> ảnh thẳng đứng.
uniform samplerExternalOES uTex;
uniform mat4 uMatrix;
in vec2 vUv; out vec4 o;
void main() { o = vec4(texture(uTex, (uMatrix * vec4(vUv.x, 1.0 - vUv.y, 0.0, 1.0)).xy).rgb, 1.0); }
