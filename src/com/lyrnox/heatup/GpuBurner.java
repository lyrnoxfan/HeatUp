package com.lyrnox.heatup;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

public final class GpuBurner {
    private static final String VERTEX_SHADER =
            "attribute vec2 aPos;\n" +
            "void main() {\n" +
            "    gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "}\n";

    private static final String FRAGMENT_SHADER_HEAD =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n" +
            "uniform float uTime;\n" +
            "uniform vec2 uRes;\n" +
            "void main() {\n" +
            "    vec2 p = (gl_FragCoord.xy / uRes) * 2.0 - 1.0;\n" +
            "    vec2 q = p;\n" +
            "    float v = 0.0;\n" +
            "    for (int i = 0; i < ";

    private static final String FRAGMENT_SHADER_TAIL =
            "; i++) {\n" +
            "        float fi = float(i);\n" +
            "        q = vec2(\n" +
            "            sin(q.x * 1.37 + uTime * 0.013 + fi * 0.01) + cos(q.y * 1.11 - fi * 0.02),\n" +
            "            cos(q.y * 1.29 + uTime * 0.017 + fi * 0.013) + sin(q.x * 1.07 + fi * 0.017)\n" +
            "        );\n" +
            "        v += dot(q, q) * 0.001;\n" +
            "    }\n" +
            "    gl_FragColor = vec4(abs(sin(v)), abs(cos(v)), 0.2, 1.0);\n" +
            "}\n";

    private volatile boolean running;
    private volatile boolean active;
    private volatile String error = "";
    private volatile int size = 64;
    private volatile int loops = 96;
    private Thread thread;

    public void start(int pbufferSize, int loopCount) {
        stop();
        this.size = Math.max(16, pbufferSize);
        this.loops = Math.max(16, loopCount);
        this.error = "";
        this.active = false;
        this.running = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                renderLoop();
            }
        }, "HeatGpu");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    private void renderLoop() {
        EGLDisplay display = EGL14.EGL_NO_DISPLAY;
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        int program = 0;
        int vertexShader = 0;
        int fragmentShader = 0;
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) {
                throw new RuntimeException("no EGL display");
            }
            int[] version = new int[2];
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                throw new RuntimeException("eglInitialize failed");
            }
            int[] configAttribs = new int[]{
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] configCount = new int[1];
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, configCount, 0)
                    || configCount[0] <= 0) {
                throw new RuntimeException("eglChooseConfig failed");
            }
            int[] contextAttribs = new int[]{
                    EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                    EGL14.EGL_NONE
            };
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0);
            if (context == null || context == EGL14.EGL_NO_CONTEXT) {
                throw new RuntimeException("eglCreateContext failed");
            }
            int s = size;
            int[] surfaceAttribs = new int[]{
                    EGL14.EGL_WIDTH, s,
                    EGL14.EGL_HEIGHT, s,
                    EGL14.EGL_NONE
            };
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttribs, 0);
            if (surface == null || surface == EGL14.EGL_NO_SURFACE) {
                throw new RuntimeException("eglCreatePbufferSurface failed");
            }
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                throw new RuntimeException("eglMakeCurrent failed");
            }

            vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
            String fragmentSource = FRAGMENT_SHADER_HEAD + loops + FRAGMENT_SHADER_TAIL;
            fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource);
            program = GLES20.glCreateProgram();
            if (program == 0) {
                throw new RuntimeException("glCreateProgram failed");
            }
            GLES20.glAttachShader(program, vertexShader);
            GLES20.glAttachShader(program, fragmentShader);
            GLES20.glLinkProgram(program);
            int[] linkStatus = new int[1];
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0);
            if (linkStatus[0] == 0) {
                String log = GLES20.glGetProgramInfoLog(program);
                throw new RuntimeException("link failed: " + log);
            }
            GLES20.glUseProgram(program);

            FloatBuffer vertices = ByteBuffer.allocateDirect(8 * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer();
            vertices.put(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f});
            vertices.position(0);

            int position = GLES20.glGetAttribLocation(program, "aPos");
            int timeLocation = GLES20.glGetUniformLocation(program, "uTime");
            int resLocation = GLES20.glGetUniformLocation(program, "uRes");
            GLES20.glViewport(0, 0, s, s);
            GLES20.glEnableVertexAttribArray(position);
            GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices);
            GLES20.glUniform2f(resLocation, (float) s, (float) s);

            active = true;
            long frame = 0L;
            while (running) {
                GLES20.glUniform1f(timeLocation, (float) (frame++ & 0xFFFFF));
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
                GLES20.glFinish();
                EGL14.eglSwapBuffers(display, surface);
            }
        } catch (Throwable t) {
            String message = t.getMessage();
            error = (message == null || message.length() == 0) ? t.getClass().getSimpleName() : message;
        } finally {
            running = false;
            active = false;
            try {
                if (program != 0) {
                    GLES20.glUseProgram(0);
                    GLES20.glDeleteProgram(program);
                }
                if (vertexShader != 0) GLES20.glDeleteShader(vertexShader);
                if (fragmentShader != 0) GLES20.glDeleteShader(fragmentShader);
            } catch (Throwable ignored) {
            }
            try {
                if (display != null && display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (surface != null && surface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(display, surface);
                    }
                    if (context != null && context != EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglDestroyContext(display, context);
                    }
                    EGL14.eglTerminate(display);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static int compileShader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        if (shader == 0) {
            throw new RuntimeException("glCreateShader failed");
        }
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(shader);
            GLES20.glDeleteShader(shader);
            throw new RuntimeException("shader compile failed: " + log);
        }
        return shader;
    }

    public void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            try {
                t.join(1500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        active = false;
    }

    public boolean isActive() {
        return active;
    }

    public String getError() {
        return error;
    }
}
