/* Aether Linux: EGL-Kontexte für virglrenderer auf Android (GPL-3.0-or-later).
 *
 * virglrenderer legt GL-Kontexte normalerweise selbst über GBM oder Mesas Plattform "surfaceless"
 * an. Android-EGL kennt beides nicht. Ohne VIRGL_RENDERER_USE_EGL ruft virglrenderer stattdessen
 * die Callbacks create_gl_context/destroy_gl_context/make_current auf; diese Datei bedient sie mit
 * dem Standard-Display des Android-Treibers (OpenGL ES 3.x). Gezeichnet wird ausschließlich in
 * Framebuffer-Objekte; eine Oberfläche braucht virglrenderer nicht. Ohne EGL_KHR_surfaceless_context
 * bekommt jeder Kontext eine 1×1-Pbuffer-Oberfläche.
 */
#include "aether_egl.h"

#include <epoxy/egl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct aether_ctx {
   EGLContext context;
   EGLSurface surface;
};

static EGLDisplay display = EGL_NO_DISPLAY;
static EGLConfig config;
static EGLContext shared_root = EGL_NO_CONTEXT;
static int surfaceless;

static int has_ext(const char *list, const char *name)
{
   size_t n = strlen(name);
   for (const char *p = list; p && (p = strstr(p, name)); p += n)
      if ((p == list || p[-1] == ' ') && (p[n] == ' ' || p[n] == '\0')) return 1;
   return 0;
}

int aether_egl_init(void)
{
   EGLint major, minor, count;
   display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
   if (display == EGL_NO_DISPLAY || !eglInitialize(display, &major, &minor)) {
      fprintf(stderr, "aether-egl: eglInitialize fehlgeschlagen (0x%x)\n", eglGetError());
      return -1;
   }
   const char *exts = eglQueryString(display, EGL_EXTENSIONS);
   surfaceless = has_ext(exts, "EGL_KHR_surfaceless_context");
   const EGLint attribs[] = {
      EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
      EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
      EGL_NONE,
   };
   if (!eglChooseConfig(display, attribs, &config, 1, &count) || count < 1) {
      fprintf(stderr, "aether-egl: keine ES3-Konfiguration\n");
      return -1;
   }
   if (!eglBindAPI(EGL_OPENGL_ES_API)) return -1;
   /* Dauerhafter Wurzelkontext für geteilte Kontexte (wie virglrenderers eigener EGL-Winsys):
    * vrend zerstört seine Probe-Kontexte wieder. */
   for (int v = 2; v >= 0 && shared_root == EGL_NO_CONTEXT; v--) {
      const EGLint ra[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, v, EGL_NONE };
      shared_root = eglCreateContext(display, config, EGL_NO_CONTEXT, ra);
   }
   if (shared_root == EGL_NO_CONTEXT) {
      fprintf(stderr, "aether-egl: kein OpenGL-ES-3-Kontext (0x%x)\n", eglGetError());
      return -1;
   }
   fprintf(stderr, "aether-egl: EGL %d.%d (%s), surfaceless=%d\n", major, minor,
           eglQueryString(display, EGL_VENDOR), surfaceless);
   return 0;
}

virgl_renderer_gl_context aether_egl_create_context(void *cookie, int scanout_idx,
                                                    struct virgl_renderer_gl_ctx_param *param)
{
   (void) cookie; (void) scanout_idx;
   const EGLint attribs[] = {
      EGL_CONTEXT_MAJOR_VERSION, param->major_ver,
      EGL_CONTEXT_MINOR_VERSION, param->minor_ver,
      EGL_NONE,
   };
   struct aether_ctx *c = calloc(1, sizeof(*c));
   if (!c) return NULL;
   c->context = eglCreateContext(display, config, param->shared ? shared_root : EGL_NO_CONTEXT, attribs);
   if (c->context == EGL_NO_CONTEXT) {
      /* vrend fragt absteigend nach Versionen (4.6 … 3.0); ein Fehlschlag ist hier normal. */
      free(c);
      return NULL;
   }
   c->surface = EGL_NO_SURFACE;
   if (!surfaceless) {
      const EGLint pb[] = { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE };
      c->surface = eglCreatePbufferSurface(display, config, pb);
      if (c->surface == EGL_NO_SURFACE) {
         eglDestroyContext(display, c->context);
         free(c);
         return NULL;
      }
   }
   return (virgl_renderer_gl_context) c;
}

void aether_egl_destroy_context(void *cookie, virgl_renderer_gl_context ctx)
{
   (void) cookie;
   struct aether_ctx *c = (struct aether_ctx *) ctx;
   if (!c) return;
   if (c->surface != EGL_NO_SURFACE) eglDestroySurface(display, c->surface);
   eglDestroyContext(display, c->context);
   free(c);
}

int aether_egl_make_current(void *cookie, int scanout_idx, virgl_renderer_gl_context ctx)
{
   (void) cookie; (void) scanout_idx;
   struct aether_ctx *c = (struct aether_ctx *) ctx;
   EGLBoolean ok = c ? eglMakeCurrent(display, c->surface, c->surface, c->context)
                     : eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
   return ok ? 0 : -1;
}
