/* Aether Linux: GPU-Geräteanalyse unter Android (GPL-3.0-or-later).
 *
 * Läuft als eigener Prozess der App (Programm libaethergpuinfo.so im nativeLibraryDir) und fragt
 * die Grafiktreiber des Geräts direkt ab: Systemeigenschaften, Geräteknoten, EGL, OpenGL ES
 * (mit echtem Render- und Lesetest), Vulkan und Android Hardware Buffer. Ausgabe: Zeilen
 * "KEY=wert" (von der App ausgewertet) und Listen mit führendem "  " (nur Bericht).
 * Nichts wird geschätzt: Was nicht abfragbar ist, steht als "unbekannt" oder Fehler da.
 */
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/hardware_buffer.h>
#include <dirent.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <time.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

static void prop(const char *key)
{
   char value[PROP_VALUE_MAX] = "";
   __system_property_get(key, value);
   printf("PROP_%s=%s\n", key, value);
}

static void node(const char *path)
{
   int exists = access(path, F_OK) == 0;
   printf("NODE %s=%s\n", path, !exists ? "fehlt" : access(path, R_OK | W_OK) == 0 ? "lesen+schreiben" : "kein Zugriff");
}

static void list_dir(const char *label, const char *dir)
{
   DIR *d = opendir(dir);
   printf("%s=%s\n", label, d ? dir : "nicht lesbar");
   if (!d) return;
   struct dirent *e;
   while ((e = readdir(d))) if (e->d_name[0] != '.') printf("  %s\n", e->d_name);
   closedir(d);
}

/* Liste wortweise, eine Erweiterung je Zeile. */
static void print_words(const char *label, const char *words)
{
   int n = 0;
   for (const char *p = words; p && *p; ) {
      while (*p == ' ') p++;
      if (!*p) break;
      n++;
      p += strcspn(p, " ");
   }
   printf("%s_COUNT=%d\n", label, n);
   for (const char *p = words; p && *p; ) {
      while (*p == ' ') p++;
      size_t len = strcspn(p, " ");
      if (len) printf("  %.*s\n", (int) len, p);
      p += len;
   }
}

static double now_ms(void)
{
   struct timespec t;
   clock_gettime(CLOCK_MONOTONIC, &t);
   return t.tv_sec * 1e3 + t.tv_nsec / 1e6;
}

static GLuint shader(GLenum type, const char *src)
{
   GLuint s = glCreateShader(type);
   glShaderSource(s, 1, &src, NULL);
   glCompileShader(s);
   GLint ok = 0;
   glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
   return ok ? s : 0;
}

/* Zeichnet ein Rechteck mit rechenintensivem Shader in ein FBO, liest das Ergebnis zurück und
 * misst die Zeit für mehrere Durchläufe. Belegt, dass der Treiber tatsächlich rendert. */
static void render_test(void)
{
   const int w = 512, h = 512, frames = 30;
   GLuint fbo, tex;
   glGenTextures(1, &tex);
   glBindTexture(GL_TEXTURE_2D, tex);
   glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
   glGenFramebuffers(1, &fbo);
   glBindFramebuffer(GL_FRAMEBUFFER, fbo);
   glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
   if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
      printf("GLES_RENDER_TEST=fehlgeschlagen (FBO unvollständig)\n");
      return;
   }
   GLuint vs = shader(GL_VERTEX_SHADER,
      "#version 300 es\nin vec2 p; void main(){ gl_Position = vec4(p, 0.0, 1.0); }");
   GLuint fs = shader(GL_FRAGMENT_SHADER,
      "#version 300 es\nprecision highp float; out vec4 c; uniform float k;\n"
      "void main(){ float v = 0.0; for (int i = 0; i < 64; i++) v += sin(gl_FragCoord.x * 0.01 + float(i) * k);\n"
      /* step(1e9, |v|) ist immer 0 (|v| <= 64), der Compiler kann die Schleife aber nicht streichen. */
      "  c = vec4(1.0, 0.5, 0.25, 1.0 - step(1e9, abs(v))); }");
   if (!vs || !fs) {
      printf("GLES_RENDER_TEST=fehlgeschlagen (Shader)\n");
      return;
   }
   GLuint prog = glCreateProgram();
   glAttachShader(prog, vs);
   glAttachShader(prog, fs);
   glBindAttribLocation(prog, 0, "p");
   glLinkProgram(prog);
   glUseProgram(prog);
   static const float quad[] = { -1, -1, 1, -1, -1, 1, 1, 1 };
   glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, quad);
   glEnableVertexAttribArray(0);
   glViewport(0, 0, w, h);
   double t0 = now_ms();
   unsigned char px[4] = { 0 };
   for (int i = 0; i < frames; i++) {
      glUniform1f(glGetUniformLocation(prog, "k"), 0.1f + i * 0.001f);
      glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
      glReadPixels(w / 2, h / 2, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px); /* erzwingt Fertigstellung */
   }
   double ms = (now_ms() - t0) / frames;
   int ok = px[0] == 255 && px[1] >= 126 && px[1] <= 129 && px[2] >= 62 && px[2] <= 65 && px[3] == 255;
   printf("GLES_RENDER_TEST=%s (Pixel %u,%u,%u,%u)\n", ok ? "ok" : "falsches Ergebnis", px[0], px[1], px[2], px[3]);
   printf("GLES_RENDER_MS_PER_FRAME=%.2f (%dx%d, 64 sin je Pixel)\n", ms, w, h);
   glDeleteProgram(prog);
   glDeleteFramebuffers(1, &fbo);
   glDeleteTextures(1, &tex);
}

static void egl_gles(void)
{
   EGLDisplay dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
   EGLint major = 0, minor = 0;
   if (dpy == EGL_NO_DISPLAY || !eglInitialize(dpy, &major, &minor)) {
      printf("EGL=fehlgeschlagen (0x%x)\n", eglGetError());
      return;
   }
   printf("EGL_VERSION=%d.%d (%s)\n", major, minor, eglQueryString(dpy, EGL_VERSION));
   printf("EGL_VENDOR=%s\n", eglQueryString(dpy, EGL_VENDOR));
   printf("EGL_CLIENT_APIS=%s\n", eglQueryString(dpy, EGL_CLIENT_APIS));
   print_words("EGL_EXTENSIONS", eglQueryString(dpy, EGL_EXTENSIONS));
   print_words("EGL_CLIENT_EXTENSIONS", eglQueryString(EGL_NO_DISPLAY, EGL_EXTENSIONS));

   const EGLint cfg_attribs[] = {
      EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE,
   };
   EGLConfig cfg;
   EGLint n = 0;
   if (!eglChooseConfig(dpy, cfg_attribs, &cfg, 1, &n) || n < 1) {
      printf("GLES=keine ES3-Konfiguration\n");
      eglTerminate(dpy);
      return;
   }
   eglBindAPI(EGL_OPENGL_ES_API);
   EGLContext ctx = EGL_NO_CONTEXT;
   int ver = 0;
   for (int v = 2; v >= 0 && ctx == EGL_NO_CONTEXT; v--) {
      const EGLint a[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, v, EGL_NONE };
      ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, a);
      ver = v;
   }
   const EGLint pb[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
   EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pb);
   if (ctx == EGL_NO_CONTEXT || surf == EGL_NO_SURFACE || !eglMakeCurrent(dpy, surf, surf, ctx)) {
      printf("GLES=Kontext fehlgeschlagen (0x%x)\n", eglGetError());
      eglTerminate(dpy);
      return;
   }
   printf("GLES_CONTEXT=3.%d\n", ver);
   printf("GL_VENDOR=%s\n", (const char *) glGetString(GL_VENDOR));
   printf("GL_RENDERER=%s\n", (const char *) glGetString(GL_RENDERER));
   printf("GL_VERSION=%s\n", (const char *) glGetString(GL_VERSION));
   printf("GL_SHADING_LANGUAGE_VERSION=%s\n", (const char *) glGetString(GL_SHADING_LANGUAGE_VERSION));
   GLint next = 0, maxtex = 0;
   glGetIntegerv(GL_NUM_EXTENSIONS, &next);
   glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxtex);
   printf("GL_MAX_TEXTURE_SIZE=%d\n", maxtex);
   printf("GL_EXTENSIONS_COUNT=%d\n", next);
   for (GLint i = 0; i < next; i++) printf("  %s\n", (const char *) glGetStringi(GL_EXTENSIONS, (GLuint) i));
   render_test();
   eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
   eglDestroySurface(dpy, surf);
   eglDestroyContext(dpy, ctx);
   eglTerminate(dpy);
}

static const char *device_type(VkPhysicalDeviceType t)
{
   switch (t) {
   case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return "integriert";
   case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return "diskret";
   case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return "virtuell";
   case VK_PHYSICAL_DEVICE_TYPE_CPU: return "CPU";
   default: return "andere";
   }
}

static void vulkan(void)
{
   void *lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
   if (!lib) {
      printf("VULKAN=nicht vorhanden (libvulkan.so)\n");
      return;
   }
   PFN_vkGetInstanceProcAddr gipa = (PFN_vkGetInstanceProcAddr) dlsym(lib, "vkGetInstanceProcAddr");
   PFN_vkEnumerateInstanceVersion eiv = (PFN_vkEnumerateInstanceVersion) gipa(NULL, "vkEnumerateInstanceVersion");
   PFN_vkCreateInstance ci = (PFN_vkCreateInstance) gipa(NULL, "vkCreateInstance");
   uint32_t iv = VK_API_VERSION_1_0;
   if (eiv) eiv(&iv);
   printf("VULKAN_LOADER=%u.%u.%u\n", VK_API_VERSION_MAJOR(iv), VK_API_VERSION_MINOR(iv), VK_API_VERSION_PATCH(iv));
   VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .pApplicationName = "aether-gpuinfo",
                             .apiVersion = iv >= VK_API_VERSION_1_1 ? VK_API_VERSION_1_1 : VK_API_VERSION_1_0 };
   VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
   VkInstance inst;
   VkResult r = ci(&ici, NULL, &inst);
   if (r != VK_SUCCESS) {
      printf("VULKAN=vkCreateInstance fehlgeschlagen (%d)\n", r);
      return;
   }
   PFN_vkEnumeratePhysicalDevices epd = (PFN_vkEnumeratePhysicalDevices) gipa(inst, "vkEnumeratePhysicalDevices");
   PFN_vkGetPhysicalDeviceProperties gpdp = (PFN_vkGetPhysicalDeviceProperties) gipa(inst, "vkGetPhysicalDeviceProperties");
   PFN_vkGetPhysicalDeviceProperties2 gpdp2 = (PFN_vkGetPhysicalDeviceProperties2) gipa(inst, "vkGetPhysicalDeviceProperties2");
   PFN_vkEnumerateDeviceExtensionProperties edep = (PFN_vkEnumerateDeviceExtensionProperties) gipa(inst, "vkEnumerateDeviceExtensionProperties");
   PFN_vkDestroyInstance di = (PFN_vkDestroyInstance) gipa(inst, "vkDestroyInstance");
   uint32_t count = 0;
   epd(inst, &count, NULL);
   printf("VULKAN_DEVICES=%u\n", count);
   VkPhysicalDevice devs[8];
   if (count > 8) count = 8;
   epd(inst, &count, devs);
   for (uint32_t i = 0; i < count; i++) {
      VkPhysicalDeviceProperties p;
      gpdp(devs[i], &p);
      printf("VULKAN_DEVICE_%u=%s\n", i, p.deviceName);
      printf("VULKAN_DEVICE_%u_API=%u.%u.%u\n", i, VK_API_VERSION_MAJOR(p.apiVersion), VK_API_VERSION_MINOR(p.apiVersion),
             VK_API_VERSION_PATCH(p.apiVersion));
      printf("VULKAN_DEVICE_%u_IDS=vendor 0x%04x, device 0x%08x, Treiber 0x%08x, %s\n", i, p.vendorID, p.deviceID,
             p.driverVersion, device_type(p.deviceType));
      if (gpdp2 && p.apiVersion >= VK_API_VERSION_1_2) {
         VkPhysicalDeviceDriverProperties drv = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
         VkPhysicalDeviceProperties2 p2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, .pNext = &drv };
         gpdp2(devs[i], &p2);
         printf("VULKAN_DEVICE_%u_DRIVER=%s (%s), Konformität %u.%u.%u.%u\n", i, drv.driverName, drv.driverInfo,
                drv.conformanceVersion.major, drv.conformanceVersion.minor, drv.conformanceVersion.subminor,
                drv.conformanceVersion.patch);
      }
      uint32_t ne = 0;
      edep(devs[i], NULL, &ne, NULL);
      VkExtensionProperties *ext = calloc(ne ? ne : 1, sizeof(*ext));
      edep(devs[i], NULL, &ne, ext);
      printf("VULKAN_DEVICE_%u_EXTENSIONS_COUNT=%u\n", i, ne);
      for (uint32_t k = 0; k < ne; k++) printf("  %s\n", ext[k].extensionName);
      free(ext);
   }
   di(inst, NULL);
}

static void hardware_buffer(void)
{
   AHardwareBuffer_Desc d = {
      .width = 256, .height = 256, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
      .usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT |
               AHARDWAREBUFFER_USAGE_CPU_READ_RARELY,
   };
   printf("AHB_SUPPORTED_RGBA8_GPU=%s\n", AHardwareBuffer_isSupported(&d) ? "ja" : "nein");
   AHardwareBuffer *b = NULL;
   int r = AHardwareBuffer_allocate(&d, &b);
   if (r == 0) {
      AHardwareBuffer_Desc got;
      AHardwareBuffer_describe(b, &got);
      printf("AHB_ALLOCATE=ok (Stride %u)\n", got.stride);
      AHardwareBuffer_release(b);
   } else {
      printf("AHB_ALLOCATE=fehlgeschlagen (%d)\n", r);
   }
}

int main(void)
{
   setvbuf(stdout, NULL, _IOLBF, 0);
   printf("AETHER_GPUINFO=1\n");
   prop("ro.product.manufacturer");
   prop("ro.product.model");
   prop("ro.build.version.release");
   prop("ro.build.version.sdk");
   prop("ro.board.platform");
   prop("ro.soc.manufacturer");
   prop("ro.soc.model");
   prop("ro.hardware");
   prop("ro.hardware.egl");
   prop("ro.hardware.vulkan");
   prop("ro.hardware.gralloc");
   node("/dev/mali0");
   node("/dev/kgsl-3d0");
   node("/dev/pvr_sync");
   node("/dev/dri/card0");
   node("/dev/dri/renderD128");
   node("/dev/dma_heap/system");
   node("/dev/dma_heap/linux,cma");
   node("/dev/ion");
   node("/dev/udmabuf");
   list_dir("VENDOR_EGL_DIR", "/vendor/lib64/egl");
   list_dir("VENDOR_HW_DIR", "/vendor/lib64/hw");
   egl_gles();
   vulkan();
   hardware_buffer();
   printf("AETHER_GPUINFO_DONE=1\n");
   return 0;
}
