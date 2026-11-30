package weworkshop.mpkg

// Generated inputs: minimal synthetic shaders, one per pattern; expected outputs from the experiment's
// Converter2.java (--shader-ext) run on these same inputs, except where noted.
internal object ShaderExtCases {
    const val SAMPLE_FRAG_IN = "uniform sampler2D g_Texture0;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tvec4 sample = texSample2D(g_Texture0, v_TexCoord); // a sample of the input\n" +
        "\tgl_FragColor = sample * 0.5;\n" +
        "}\n"

    const val SAMPLE_FRAG_OUT = "uniform sampler2D g_Texture0;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tvec4 _sample = texSample2D(g_Texture0, v_TexCoord); // a sample of the input\n" +
        "\tgl_FragColor = _sample * 0.5;\n" +
        "}\n"

    const val GODRAYS_FRAG_IN = "uniform sampler2D g_Texture0;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tconst int sampleCount = 30;\n" +
        "\tconst float sampleDrop = sampleCount - 1;\n" +
        "\tvec4 albedo = vec4(0.0, 0.0, 0.0, 0.0);\n" +
        "\tfor (int i = 0; i < sampleCount; ++i)\n" +
        "\t{\n" +
        "\t\talbedo += texSample2D(g_Texture0, v_TexCoord) * (i / sampleDrop);\n" +
        "\t}\n" +
        "\tgl_FragColor = albedo * (30 / 50.0);\n" +
        "}\n"

    const val GODRAYS_FRAG_OUT = "uniform sampler2D g_Texture0;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tconst float sampleCount = 30.0;\n" +
        "\tconst float sampleDrop = sampleCount - 1.0;\n" +
        "\tvec4 albedo = vec4(0.0, 0.0, 0.0, 0.0);\n" +
        "\tfor (float i = 0.0; i < sampleCount; ++i)\n" +
        "\t{\n" +
        "\t\talbedo += texSample2D(g_Texture0, v_TexCoord) * (i / sampleDrop);\n" +
        "\t}\n" +
        "\tgl_FragColor = albedo * (30.0 / 50.0);\n" +
        "}\n"

    const val SUFFIX_VERT_IN = "attribute vec3 a_Position;\n" +
        "varying vec2 v_Offset;\n" +
        "void main() {\n" +
        "\tv_Offset = vec2(0.5f, .25F) * 2.0;\n" +
        "\tfloat f0f = 1.0;\n" +
        "\tgl_Position = vec4(a_Position * f0f, 1.0);\n" +
        "}\n"

    const val SUFFIX_VERT_OUT = "attribute vec3 a_Position;\n" +
        "varying vec2 v_Offset;\n" +
        "void main() {\n" +
        "\tv_Offset = vec2(0.5, .25) * 2.0;\n" +
        "\tfloat f0f = 1.0;\n" +
        "\tgl_Position = vec4(a_Position * f0f, 1.0);\n" +
        "}\n"

    const val MIX_FRAG_IN = "uniform sampler2D g_Texture0;\n" +
        "uniform float g_Mix;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tvec4 albedo = texSample2D(g_Texture0, v_TexCoord);\n" +
        "\tvec3 shifted = albedo.gbr;\n" +
        "\talbedo.rgb = mix(albedo, shifted, g_Mix);\n" +
        "\tgl_FragColor = albedo;\n" +
        "}\n"

    const val MIX_FRAG_OUT = "uniform sampler2D g_Texture0;\n" +
        "uniform float g_Mix;\n" +
        "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tvec4 albedo = texSample2D(g_Texture0, v_TexCoord);\n" +
        "\tvec3 shifted = albedo.gbr;\n" +
        "\talbedo.rgb = mix(albedo.rgb, shifted, g_Mix);\n" +
        "\tgl_FragColor = albedo;\n" +
        "}\n"

    const val MIXNEG_FRAG_IN = "uniform float g_Mix;\n" +
        "varying vec3 v_Color;\n" +
        "void main() {\n" +
        "\tvec3 color = v_Color;\n" +
        "\tcolor.rgb = mix(color, v_Color.bgr, g_Mix);\n" +
        "\tgl_FragColor = vec4(color, 1.0);\n" +
        "}\n"

    const val MIXNEG_FRAG_OUT = "uniform float g_Mix;\n" +
        "varying vec3 v_Color;\n" +
        "void main() {\n" +
        "\tvec3 color = v_Color;\n" +
        "\tcolor.rgb = mix(color, v_Color.bgr, g_Mix);\n" +
        "\tgl_FragColor = vec4(color, 1.0);\n" +
        "}\n"

    const val FRACT_FRAG_IN = "varying vec2 v_TexCoord;\n" +
        "\n" +
        "const float fract(float x) {\n" +
        "    return x - floor(x);\n" +
        "}\n" +
        "\n" +
        "float noise(vec2 p) {\n" +
        "    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);\n" +
        "}\n" +
        "\n" +
        "void main() {\n" +
        "    gl_FragColor = vec4(vec3(noise(v_TexCoord)), 1.0);\n" +
        "}\n"

    const val FRACT_FRAG_OUT = "varying vec2 v_TexCoord;\n" +
        "\n" +
        "// [mpkg] removed redefinition of built-in fract()\n" +
        "\n" +
        "float noise(vec2 p) {\n" +
        "    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);\n" +
        "}\n" +
        "\n" +
        "void main() {\n" +
        "    gl_FragColor = vec4(vec3(noise(v_TexCoord)), 1.0);\n" +
        "}\n"

    const val FRACTNEG_FRAG_IN = "varying vec2 v_TexCoord;\n" +
        "\n" +
        "float fract(float x) {\n" +
        "    return x - floor(x) * 0.5;\n" +
        "}\n" +
        "\n" +
        "void main() {\n" +
        "    gl_FragColor = vec4(vec3(fract(v_TexCoord.x)), 1.0);\n" +
        "}\n"

    const val FRACTNEG_FRAG_OUT = "varying vec2 v_TexCoord;\n" +
        "\n" +
        "float fract(float x) {\n" +
        "    return x - floor(x) * 0.5;\n" +
        "}\n" +
        "\n" +
        "void main() {\n" +
        "    gl_FragColor = vec4(vec3(fract(v_TexCoord.x)), 1.0);\n" +
        "}\n"

    const val POSITION_FRAG_IN = "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tfloat n = fract(sin(gl_Position.x) * 100.0); // gl_Position here is the pixel\n" +
        "\tgl_FragColor = vec4(n, n, n, 1.0);\n" +
        "}\n"

    const val POSITION_FRAG_OUT = "varying vec2 v_TexCoord;\n" +
        "void main() {\n" +
        "\tfloat n = fract(sin(gl_FragCoord.x) * 100.0); // gl_Position here is the pixel\n" +
        "\tgl_FragColor = vec4(n, n, n, 1.0);\n" +
        "}\n"

    const val POSITION_VERT_IN = "attribute vec3 a_Position;\n" +
        "void main() {\n" +
        "\tgl_Position = vec4(a_Position, 1.0);\n" +
        "}\n"

    const val POSITION_VERT_OUT = "attribute vec3 a_Position;\n" +
        "void main() {\n" +
        "\tgl_Position = vec4(a_Position, 1.0);\n" +
        "}\n"

    const val TANH_FRAG_IN = "varying vec2 v_TexCoord;\n" +
        "uniform float g_Glow;\n" +
        "\n" +
        "vec3 glow(vec3 c) {\n" +
        "\treturn c * g_Glow;\n" +
        "}\n" +
        "\n" +
        "void main() {\n" +
        "\tvec3 c = tanh(glow(vec3(v_TexCoord, 1.0)));\n" +
        "\tfloat a = tanh (c.x);\n" +
        "\tgl_FragColor = vec4(c, a);\n" +
        "}\n"

    const val TANH_FRAG_OUT = "varying vec2 v_TexCoord;\n" +
        "uniform float g_Glow;\n" +
        "\n" +
        "// [mpkg] tanh() is GLSL ES 3.00 only; numerically stable form valid in ES 1.00 and 3.00\n" +
        "float _we_tanh(float x) { float e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "vec2 _we_tanh(vec2 x) { vec2 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "vec3 _we_tanh(vec3 x) { vec3 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "vec4 _we_tanh(vec4 x) { vec4 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "\n" +
        "vec3 glow(vec3 c) {\n" +
        "\treturn c * g_Glow;\n" +
        "}\n" +
        "\n" +
        "void main() {\n" +
        "\tvec3 c = _we_tanh(glow(vec3(v_TexCoord, 1.0)));\n" +
        "\tfloat a = _we_tanh (c.x);\n" +
        "\tgl_FragColor = vec4(c, a);\n" +
        "}\n"

    const val TANHOWN_FRAG_IN = "varying vec2 v_TexCoord;\n" +
        "float tanh(float x) {\n" +
        "\tfloat e = exp(2.0 * x);\n" +
        "\treturn (e - 1.0) / (e + 1.0);\n" +
        "}\n" +
        "void main() {\n" +
        "\tgl_FragColor = vec4(tanh(v_TexCoord.x));\n" +
        "}\n"

    const val TANHOWN_FRAG_OUT = "varying vec2 v_TexCoord;\n" +
        "// [mpkg] tanh() is GLSL ES 3.00 only; numerically stable form valid in ES 1.00 and 3.00\n" +
        "float _we_tanh(float x) { float e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "vec2 _we_tanh(vec2 x) { vec2 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "vec3 _we_tanh(vec3 x) { vec3 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "vec4 _we_tanh(vec4 x) { vec4 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\n" +
        "\n" +
        "float _we_tanh(float x) {\n" +
        "\tfloat e = exp(2.0 * x);\n" +
        "\treturn (e - 1.0) / (e + 1.0);\n" +
        "}\n" +
        "void main() {\n" +
        "\tgl_FragColor = vec4(_we_tanh(v_TexCoord.x));\n" +
        "}\n"

    const val PILLAR_FRAG_IN = "varying vec2 v_TexCoord;\r\n" +
        "uniform vec3 g_Screen;\r\n" +
        "\r\n" +
        "const float fract(float x) {\r\n" +
        "    return x - floor(x);\r\n" +
        "}\r\n" +
        "\r\n" +
        "vec2 rotate(vec2 v, float a) {\r\n" +
        "    return vec2(v.x * cos(a) - v.y * sin(a), v.x * sin(a) + v.y * cos(a));\r\n" +
        "}\r\n" +
        "\r\n" +
        "void main() {\r\n" +
        "    vec3 color = vec3(0.0);\r\n" +
        "    float depth = 0.1;\r\n" +
        "    for (float i = 0.0; i < 100.0; i++) {\r\n" +
        "        vec2 p = rotate(v_TexCoord * depth, depth);\r\n" +
        "        float d = abs(length(cos(vec3(p, depth).xz)) - 0.2) * 0.15 + 0.01;\r\n" +
        "        color += vec3(p, 1.0) / d;\r\n" +
        "        depth += d;\r\n" +
        "    }\r\n" +
        "    color = tanh(color * 0.002);\r\n" +
        "    color -= fract(sin(gl_Position.x)) / 15.0;\r\n" +
        "    gl_FragColor = vec4(color, 1.0);\r\n" +
        "}\r\n"

    const val PILLAR_FRAG_OUT = "varying vec2 v_TexCoord;\r\n" +
        "uniform vec3 g_Screen;\r\n" +
        "\r\n" +
        "// [mpkg] removed redefinition of built-in fract()\r\n" +
        "\r\n" +
        "// [mpkg] tanh() is GLSL ES 3.00 only; numerically stable form valid in ES 1.00 and 3.00\r\n" +
        "float _we_tanh(float x) { float e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\r\n" +
        "vec2 _we_tanh(vec2 x) { vec2 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\r\n" +
        "vec3 _we_tanh(vec3 x) { vec3 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\r\n" +
        "vec4 _we_tanh(vec4 x) { vec4 e = exp(-2.0 * abs(x)); return sign(x) * (1.0 - e) / (1.0 + e); }\r\n" +
        "\r\n" +
        "vec2 rotate(vec2 v, float a) {\r\n" +
        "    return vec2(v.x * cos(a) - v.y * sin(a), v.x * sin(a) + v.y * cos(a));\r\n" +
        "}\r\n" +
        "\r\n" +
        "void main() {\r\n" +
        "    vec3 color = vec3(0.0);\r\n" +
        "    float depth = 0.1;\r\n" +
        "    for (float i = 0.0; i < 100.0; i++) {\r\n" +
        "        vec2 p = rotate(v_TexCoord * depth, depth);\r\n" +
        "        float d = abs(length(cos(vec3(p, depth).xz)) - 0.2) * 0.15 + 0.01;\r\n" +
        "        color += vec3(p, 1.0) / d;\r\n" +
        "        depth += d;\r\n" +
        "    }\r\n" +
        "    color = _we_tanh(color * 0.002);\r\n" +
        "    color -= fract(sin(gl_FragCoord.x)) / 15.0;\r\n" +
        "    gl_FragColor = vec4(color, 1.0);\r\n" +
        "}\r\n"

}
