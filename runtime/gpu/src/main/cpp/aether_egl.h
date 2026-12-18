/* Aether Linux: EGL-Kontexte für virglrenderer auf Android (GPL-3.0-or-later). */
#pragma once
#include "virglrenderer.h"

int aether_egl_init(void);
virgl_renderer_gl_context aether_egl_create_context(void *cookie, int scanout_idx,
                                                    struct virgl_renderer_gl_ctx_param *param);
void aether_egl_destroy_context(void *cookie, virgl_renderer_gl_context ctx);
int aether_egl_make_current(void *cookie, int scanout_idx, virgl_renderer_gl_context ctx);
