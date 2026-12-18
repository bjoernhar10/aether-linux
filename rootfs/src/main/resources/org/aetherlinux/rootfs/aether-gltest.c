// SPDX-License-Identifier: GPL-3.0-or-later
// Von Aether Linux erzeugt – Grafik-Selbsttest im Gast (ADR-044).
//
// Rendert mit dem Mesa-Treiber, den GALLIUM_DRIVER wählt (llvmpipe oder virpipe = VirGL über den
// Server der App), ein Rechteck mit rechenintensivem Shader in ein FBO, liest Pixel zurück und
// misst die Zeit. Ausgabe KEY=VALUE; Exit 0 nur, wenn das Bild stimmt. Der Renderer-Name allein
// ist kein Erfolg: geprüft wird das gerenderte Ergebnis.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

static double now_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1e3 + t.tv_nsec / 1e6;
}

static GLuint shader(GLenum type, const char *src)
{
    GLuint s = glCreateShader(type);
    GLint ok = 0;
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    return ok ? s : 0;
}

static int fail(const char *what)
{
    printf("GLTEST=fehlgeschlagen (%s, EGL 0x%x)\n", what, eglGetError());
    return 1;
}

int main(void)
{
    const int w = 512, h = 512, frames = 30;
    PFNEGLGETPLATFORMDISPLAYEXTPROC get_display =
        (PFNEGLGETPLATFORMDISPLAYEXTPROC) eglGetProcAddress("eglGetPlatformDisplayEXT");
    if (!get_display) return fail("eglGetPlatformDisplayEXT fehlt");
    EGLDisplay dpy = get_display(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL);
    EGLint major, minor;
    if (dpy == EGL_NO_DISPLAY || !eglInitialize(dpy, &major, &minor)) return fail("eglInitialize");
    if (!eglBindAPI(EGL_OPENGL_ES_API)) return fail("eglBindAPI");
    static const EGLint ctx_attr[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_NONE };
    EGLContext ctx = eglCreateContext(dpy, EGL_NO_CONFIG_KHR, EGL_NO_CONTEXT, ctx_attr);
    if (ctx == EGL_NO_CONTEXT) return fail("eglCreateContext");
    if (!eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, ctx)) return fail("eglMakeCurrent");

    printf("GLTEST_RENDERER=%s\n", (const char *) glGetString(GL_RENDERER));
    printf("GLTEST_VERSION=%s\n", (const char *) glGetString(GL_VERSION));

    GLuint fbo, tex, vbo;
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return fail("FBO unvollständig");
    GLuint vs = shader(GL_VERTEX_SHADER, "#version 300 es\nin vec2 p; void main(){ gl_Position = vec4(p, 0.0, 1.0); }");
    GLuint fs = shader(GL_FRAGMENT_SHADER,
        "#version 300 es\nprecision highp float; out vec4 c; uniform float k;\n"
        "void main(){ float v = 0.0; for (int i = 0; i < 64; i++) v += sin(gl_FragCoord.x * 0.01 + float(i) * k);\n"
        "  c = vec4(1.0, 0.5, 0.25, 1.0 - step(1e9, abs(v))); }");
    if (!vs || !fs) return fail("Shader");
    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glBindAttribLocation(prog, 0, "p");
    glLinkProgram(prog);
    glUseProgram(prog);
    static const float quad[] = { -1, -1, 1, -1, -1, 1, 1, 1 };
    glGenBuffers(1, &vbo);
    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof quad, quad, GL_STATIC_DRAW);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, NULL);
    glEnableVertexAttribArray(0);
    glViewport(0, 0, w, h);

    unsigned char px[4] = { 0 };
    double t0 = now_ms();
    for (int i = 0; i < frames; i++) {
        glUniform1f(glGetUniformLocation(prog, "k"), 0.1f + i * 0.001f);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glReadPixels(w / 2, h / 2, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px); // erzwingt Fertigstellung
    }
    double ms = (now_ms() - t0) / frames;
    int ok = glGetError() == GL_NO_ERROR && px[0] == 255 && px[1] >= 126 && px[1] <= 129 &&
             px[2] >= 62 && px[2] <= 65 && px[3] == 255;
    printf("GLTEST_MS_PER_FRAME=%.2f\n", ms);
    printf("GLTEST=%s (Pixel %u,%u,%u,%u)\n", ok ? "ok" : "falsches Ergebnis", px[0], px[1], px[2], px[3]);
    eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    eglDestroyContext(dpy, ctx);
    eglTerminate(dpy);
    return ok ? 0 : 1;
}
