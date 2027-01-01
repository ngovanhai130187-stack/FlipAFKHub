package android.opengl;

import java.nio.*;
import org.lwjgl.system.MemoryUtil;

/** Thay lớp cùng tên của Android khi chạy trên máy tính. */
public final class GLES30 {
    public static final int GL_CLAMP_TO_EDGE = org.lwjgl.opengles.GLES30.GL_CLAMP_TO_EDGE;
    public static final int GL_COLOR_ATTACHMENT0 = org.lwjgl.opengles.GLES30.GL_COLOR_ATTACHMENT0;
    public static final int GL_COMPILE_STATUS = org.lwjgl.opengles.GLES30.GL_COMPILE_STATUS;
    public static final int GL_EXTENSIONS = org.lwjgl.opengles.GLES30.GL_EXTENSIONS;
    public static final int GL_FLOAT = org.lwjgl.opengles.GLES30.GL_FLOAT;
    public static final int GL_FRAGMENT_SHADER = org.lwjgl.opengles.GLES30.GL_FRAGMENT_SHADER;
    public static final int GL_FRAMEBUFFER = org.lwjgl.opengles.GLES30.GL_FRAMEBUFFER;
    public static final int GL_FRAMEBUFFER_COMPLETE = org.lwjgl.opengles.GLES30.GL_FRAMEBUFFER_COMPLETE;
    public static final int GL_HALF_FLOAT = org.lwjgl.opengles.GLES30.GL_HALF_FLOAT;
    public static final int GL_LINEAR = org.lwjgl.opengles.GLES30.GL_LINEAR;
    public static final int GL_LINEAR_MIPMAP_LINEAR = org.lwjgl.opengles.GLES30.GL_LINEAR_MIPMAP_LINEAR;
    public static final int GL_LINK_STATUS = org.lwjgl.opengles.GLES30.GL_LINK_STATUS;
    public static final int GL_MAX_TEXTURE_SIZE = org.lwjgl.opengles.GLES30.GL_MAX_TEXTURE_SIZE;
    public static final int GL_NEAREST = org.lwjgl.opengles.GLES30.GL_NEAREST;
    public static final int GL_NO_ERROR = org.lwjgl.opengles.GLES30.GL_NO_ERROR;
    public static final int GL_RGBA = org.lwjgl.opengles.GLES30.GL_RGBA;
    public static final int GL_RGBA16F = org.lwjgl.opengles.GLES30.GL_RGBA16F;
    public static final int GL_RGBA32F = org.lwjgl.opengles.GLES30.GL_RGBA32F;
    public static final int GL_RGBA8 = org.lwjgl.opengles.GLES30.GL_RGBA8;
    public static final int GL_SCISSOR_TEST = org.lwjgl.opengles.GLES30.GL_SCISSOR_TEST;
    public static final int GL_TEXTURE0 = org.lwjgl.opengles.GLES30.GL_TEXTURE0;
    public static final int GL_TEXTURE_2D = org.lwjgl.opengles.GLES30.GL_TEXTURE_2D;
    public static final int GL_TEXTURE_3D = org.lwjgl.opengles.GLES30.GL_TEXTURE_3D;
    public static final int GL_TEXTURE_MAG_FILTER = org.lwjgl.opengles.GLES30.GL_TEXTURE_MAG_FILTER;
    public static final int GL_TEXTURE_MIN_FILTER = org.lwjgl.opengles.GLES30.GL_TEXTURE_MIN_FILTER;
    public static final int GL_TEXTURE_WRAP_R = org.lwjgl.opengles.GLES30.GL_TEXTURE_WRAP_R;
    public static final int GL_TEXTURE_WRAP_S = org.lwjgl.opengles.GLES30.GL_TEXTURE_WRAP_S;
    public static final int GL_TEXTURE_WRAP_T = org.lwjgl.opengles.GLES30.GL_TEXTURE_WRAP_T;
    public static final int GL_TRIANGLES = org.lwjgl.opengles.GLES30.GL_TRIANGLES;
    public static final int GL_UNSIGNED_BYTE = org.lwjgl.opengles.GLES30.GL_UNSIGNED_BYTE;
    public static final int GL_VERTEX_SHADER = org.lwjgl.opengles.GLES30.GL_VERTEX_SHADER;
    private static ByteBuffer b(Buffer x) { return (ByteBuffer) x; }
    private static long addr(Buffer x) { return x == null ? 0 : MemoryUtil.memAddress(b(x)); }
    public static int glCreateProgram() { return org.lwjgl.opengles.GLES30.glCreateProgram(); }
    public static int glCreateShader(int k) { return org.lwjgl.opengles.GLES30.glCreateShader(k); }
    public static void glShaderSource(int s, String t) { org.lwjgl.opengles.GLES30.glShaderSource(s, t); }
    public static void glCompileShader(int s) { org.lwjgl.opengles.GLES30.glCompileShader(s); }
    public static void glGetShaderiv(int s, int p, int[] o, int i) { o[i] = org.lwjgl.opengles.GLES30.glGetShaderi(s, p); }
    public static String glGetShaderInfoLog(int s) { return org.lwjgl.opengles.GLES30.glGetShaderInfoLog(s); }
    public static void glAttachShader(int p, int s) { org.lwjgl.opengles.GLES30.glAttachShader(p, s); }
    public static void glLinkProgram(int p) { org.lwjgl.opengles.GLES30.glLinkProgram(p); }
    public static void glGetProgramiv(int s, int p, int[] o, int i) { o[i] = org.lwjgl.opengles.GLES30.glGetProgrami(s, p); }
    public static String glGetProgramInfoLog(int s) { return org.lwjgl.opengles.GLES30.glGetProgramInfoLog(s); }
    public static void glDeleteShader(int s) { org.lwjgl.opengles.GLES30.glDeleteShader(s); }
    public static void glDeleteProgram(int s) { org.lwjgl.opengles.GLES30.glDeleteProgram(s); }
    public static void glUseProgram(int s) { org.lwjgl.opengles.GLES30.glUseProgram(s); }
    public static int glGetUniformLocation(int p, String n) { return org.lwjgl.opengles.GLES30.glGetUniformLocation(p, n); }
    public static void glActiveTexture(int t) { org.lwjgl.opengles.GLES30.glActiveTexture(t); }
    public static void glBindTexture(int t, int i) { org.lwjgl.opengles.GLES30.glBindTexture(t, i); }
    public static void glUniform1i(int l, int a) { org.lwjgl.opengles.GLES30.glUniform1i(l, a); }
    public static void glUniform2i(int l, int a, int c) { org.lwjgl.opengles.GLES30.glUniform2i(l, a, c); }
    public static void glUniform1f(int l, float a) { org.lwjgl.opengles.GLES30.glUniform1f(l, a); }
    public static void glUniform2f(int l, float a, float c) { org.lwjgl.opengles.GLES30.glUniform2f(l, a, c); }
    public static void glUniform3f(int l, float a, float c, float d) { org.lwjgl.opengles.GLES30.glUniform3f(l, a, c, d); }
    public static void glUniform4f(int l, float a, float c, float d, float e) { org.lwjgl.opengles.GLES30.glUniform4f(l, a, c, d, e); }
    public static void glUniformMatrix4fv(int l, int n, boolean t, float[] m, int o) { org.lwjgl.opengles.GLES30.glUniformMatrix4fv(l, t, m); }
    public static String glGetString(int n) { return org.lwjgl.opengles.GLES30.glGetString(n); }
    public static void glGetIntegerv(int n, int[] o, int i) { o[i] = org.lwjgl.opengles.GLES30.glGetInteger(n); }
    public static void glGenVertexArrays(int n, int[] o, int i) { o[i] = org.lwjgl.opengles.GLES30.glGenVertexArrays(); }
    public static void glBindVertexArray(int n) { org.lwjgl.opengles.GLES30.glBindVertexArray(n); }
    public static void glDeleteVertexArrays(int n, int[] o, int i) { org.lwjgl.opengles.GLES30.glDeleteVertexArrays(o[i]); }
    public static void glGenTextures(int n, int[] o, int i) { o[i] = org.lwjgl.opengles.GLES30.glGenTextures(); }
    public static void glDeleteTextures(int n, int[] o, int i) { org.lwjgl.opengles.GLES30.glDeleteTextures(o[i]); }
    public static void glTexParameteri(int t, int p, int v) { org.lwjgl.opengles.GLES30.glTexParameteri(t, p, v); }
    public static void glTexImage2D(int t, int l, int f, int w, int h, int b, int g, int y, Buffer p) { org.lwjgl.opengles.GLES30.glTexImage2D(t, l, f, w, h, b, g, y, addr(p)); }
    public static void glTexSubImage2D(int t, int l, int x, int y, int w, int h, int g, int k, Buffer p) { org.lwjgl.opengles.GLES30.glTexSubImage2D(t, l, x, y, w, h, g, k, addr(p)); }
    public static void glTexImage3D(int t, int l, int f, int w, int h, int d, int b, int g, int y, Buffer p) { org.lwjgl.opengles.GLES30.glTexImage3D(t, l, f, w, h, d, b, g, y, addr(p)); }
    public static void glGenerateMipmap(int t) { org.lwjgl.opengles.GLES30.glGenerateMipmap(t); }
    public static void glGenFramebuffers(int n, int[] o, int i) { o[i] = org.lwjgl.opengles.GLES30.glGenFramebuffers(); }
    public static void glDeleteFramebuffers(int n, int[] o, int i) { org.lwjgl.opengles.GLES30.glDeleteFramebuffers(o[i]); }
    public static void glBindFramebuffer(int t, int i) { org.lwjgl.opengles.GLES30.glBindFramebuffer(t, i); }
    public static void glFramebufferTexture2D(int t, int a, int x, int i, int l) { org.lwjgl.opengles.GLES30.glFramebufferTexture2D(t, a, x, i, l); }
    public static void glDrawBuffers(int n, int[] a, int o) { org.lwjgl.opengles.GLES30.glDrawBuffers(a); }
    public static int glCheckFramebufferStatus(int t) { return org.lwjgl.opengles.GLES30.glCheckFramebufferStatus(t); }
    public static void glViewport(int x, int y, int w, int h) { org.lwjgl.opengles.GLES30.glViewport(x, y, w, h); }
    public static void glScissor(int x, int y, int w, int h) { org.lwjgl.opengles.GLES30.glScissor(x, y, w, h); }
    public static void glEnable(int c) { org.lwjgl.opengles.GLES30.glEnable(c); }
    public static void glDisable(int c) { org.lwjgl.opengles.GLES30.glDisable(c); }
    public static void glDrawArrays(int m, int f, int n) { org.lwjgl.opengles.GLES30.glDrawArrays(m, f, n); }
    public static void glFlush() { org.lwjgl.opengles.GLES30.glFlush(); }
    public static void glReadPixels(int x, int y, int w, int h, int g, int t, Buffer p) { org.lwjgl.opengles.GLES30.glReadPixels(x, y, w, h, g, t, b(p)); }
    public static int glGetError() { return org.lwjgl.opengles.GLES30.glGetError(); }
}
