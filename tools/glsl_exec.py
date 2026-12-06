#!/usr/bin/env python3
"""Execute this project's GLSL shaders on the CPU, so their claims can be measured.

A shader compiles or it does not; whether it *computes the right image* is a different question that
only running it answers. There is no GL driver in this environment and the Android SDK bindings
expose no way to time or read back a shader from a script, so this translates the GLSL subset the
project uses into Python and runs it per output pixel.

Supported subset — deliberately small, and it raises on anything else rather than guessing:

  * types `float`, `int`, `bool`, `vec2`, `vec3`, `vec4` and their constructors
  * `const`, `uniform`, `varying`, `attribute` declarations
  * functions, including `inout` parameters (a call with `inout` must be a statement)
  * assignment and compound assignment, declarations with initialisers, multiple declarators
  * `if`/`else`, `for` (translated to `while`), `break`, `continue`, `return`
  * `?:`, `&&`, `||`, comparisons, arithmetic, swizzles of any length
  * `texture2D` on a bound image, with the fetch defined by the caller

Everything is evaluated per pixel with numpy scalars, so `if` conditions are ordinary Python
truthiness. That is what the shaders do — no condition in them depends on a whole image.

Requires numpy.
"""

from __future__ import annotations

import re
from typing import Callable

import numpy as np

F32 = np.float32

TYPE_WORDS = {"float", "int", "bool", "void", "vec2", "vec3", "vec4", "mat2", "mat3"}
CONSTRUCTORS = {"vec2", "vec3", "vec4", "float", "int", "bool"}

# ------------------------------------------------------------------ value helpers

def _sw(value, comps: str):
    """Swizzle. Single component returns a scalar; several return an array."""
    idx = [{"x": 0, "y": 1, "z": 2, "w": 3,
            "r": 0, "g": 1, "b": 2, "a": 3}[c] for c in comps]
    if len(idx) == 1:
        return value[idx[0]]
    return np.array([value[i] for i in idx], dtype=F32)


def _components(args) -> list:
    """GLSL constructor flattening: `vec4(v3, 1.0)` is four components, not two."""
    out: list = []
    for a in args:
        if isinstance(a, np.ndarray):
            out.extend(list(a))
        else:
            out.append(a)
    return out


def _make(n: int, args):
    comps = _components(args)
    if len(comps) == 1:
        return np.full(n, comps[0], dtype=F32)
    if len(comps) < n:
        raise ValueError(f"vec{n} needs {n} components, got {len(comps)}")
    return np.array(comps[:n], dtype=F32)


def vec2(*args) -> np.ndarray:
    return _make(2, args)


def vec3(*args) -> np.ndarray:
    return _make(3, args)


def vec4(*args) -> np.ndarray:
    return _make(4, args)


def _min(*a):
    out = a[0]
    for v in a[1:]:
        out = np.minimum(out, v)
    return out


def _max(*a):
    out = a[0]
    for v in a[1:]:
        out = np.maximum(out, v)
    return out


def _tern(c, a, b):
    return np.where(c, a, b) if isinstance(c, np.ndarray) else (a if c else b)


def _and(a, b):
    return bool(a) and bool(b)


def _or(a, b):
    return bool(a) or bool(b)


def _not(a):
    return not bool(a)


def _fmt(x, digits=6):
    try:
        return f"{float(x):.{digits}f}"
    except (TypeError, ValueError):
        return repr(x)


def _as_lvalue(expr: str) -> str:
    """`_sw(dir, "x")` is a read; on the left of an assignment it must become `dir[0]`."""
    m = re.fullmatch(r'_sw\((\w+), "(\w)"\)', expr)
    if m:
        return f"{m.group(1)}[{SWIZZLE_INDEX[m.group(2)]}]"
    if re.fullmatch(r'_sw\(.*\)', expr):
        raise SyntaxError("multi-component swizzle on the left of an assignment is not supported")
    return expr


SWIZZLE_INDEX = {"x": 0, "y": 1, "z": 2, "w": 3, "r": 0, "g": 1, "b": 2, "a": 3}


BUILTINS: dict[str, object] = {
    "vec2": vec2,
    "vec3": vec3,
    "vec4": vec4,
    "float": lambda x: F32(x),
    "int": lambda x: int(x),
    "bool": lambda x: bool(x),
    "min": _min,
    "max": _max,
    "clamp": lambda x, lo, hi: np.minimum(np.maximum(x, lo), hi),
    "abs": np.abs,
    "floor": np.floor,
    "ceil": np.ceil,
    "sqrt": np.sqrt,
    "abs": np.abs,
    "exp2": np.exp2,
    "pow": lambda a, b: np.power(a, b),
    "dot": lambda a, b: F32(np.dot(a, b)),
    "length": lambda a: F32(np.sqrt(np.dot(a, a))),
    "inversesqrt": lambda x: F32(1.0) / np.sqrt(x),
    "step": lambda edge, x: np.where(x < edge, F32(0.0), F32(1.0)),
    "mix": lambda a, b, t: a + (b - a) * t,
    "sign": np.sign,
    "fract": lambda x: x - np.floor(x),
    "_sw": _sw,
    "_tern": _tern,
    "_and": _and,
    "_or": _or,
    "_not": _not,
}

# ------------------------------------------------------------------ lexer

TOKEN_RE = re.compile(
    r"""
    (?P<ws>\s+)
  | (?P<num>(?:\d+\.\d*|\.\d+|\d+)(?:[eE][+-]?\d+)?)
  | (?P<id>[A-Za-z_]\w*)
  | (?P<op><<=|>>=|\+\+|--|\+=|-=|\*=|/=|<=|>=|==|!=|&&|\|\||[-+*/%<>=!?:.,;(){}\[\]])
""",
    re.VERBOSE,
)


class Token:
    __slots__ = ("kind", "text")

    def __init__(self, kind: str, text: str):
        self.kind = kind
        self.text = text

    def __repr__(self) -> str:
        return f"{self.kind}:{self.text}"


def tokenize(source: str, name: str = "shader") -> list[Token]:
    # Strip preprocessor noise; the interpreter has no opinion on precision.
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    source = re.sub(r"//[^\n]*", "", source)
    source = re.sub(r"^\s*#.*$", "", source, flags=re.M)
    # Kotlin string interpolation from the shader factory functions.
    source = re.sub(r"\$\{[^}]*\}", "", source)
    source = re.sub(r"^\s*precision\s+\w+\s+\w+\s*;\s*$", "", source, flags=re.M)

    tokens: list[Token] = []
    pos = 0
    while pos < len(source):
        m = TOKEN_RE.match(source, pos)
        if not m:
            line = source[:pos].count("\n") + 1
            raise SyntaxError(f"{name}: cannot tokenize at line {line}: {source[pos:pos + 30]!r}")
        pos = m.end()
        if m.lastgroup == "ws":
            continue
        tokens.append(Token(m.lastgroup, m.group()))
    return tokens


# ------------------------------------------------------------------ parser

class Parser:
    """Recursive descent over the token stream, emitting Python as it goes."""

    def __init__(self, tokens: list[Token], name: str):
        self.t = tokens
        self.i = 0
        self.name = name
        self.functions: dict[str, list[str]] = {}   # name -> inout parameter names
        self.globals: list[str] = []

    # -- token helpers
    def peek(self, offset: int = 0) -> Token | None:
        j = self.i + offset
        return self.t[j] if j < len(self.t) else None

    def at(self, text: str, offset: int = 0) -> bool:
        tok = self.peek(offset)
        return tok is not None and tok.text == text

    def take(self, expect: str | None = None) -> Token:
        tok = self.peek()
        if tok is None:
            raise SyntaxError(f"{self.name}: unexpected end of shader (wanted {expect!r})")
        if expect is not None and tok.text != expect:
            raise SyntaxError(f"{self.name}: wanted {expect!r}, got {tok.text!r}")
        self.i += 1
        return tok

    def eof(self) -> bool:
        return self.i >= len(self.t)

    # -- top level
    def parse(self) -> list[str]:
        lines: list[str] = []
        while not self.eof():
            tok = self.peek()
            assert tok is not None
            if tok.text in ("uniform", "varying", "attribute"):
                while not self.at(";"):
                    self.take()
                self.take(";")
                continue
            if tok.text == "const":
                self.take()
                lines.append(self.declaration(top_level=True))
                continue
            if tok.text == "struct":
                raise SyntaxError(f"{self.name}: structs are not supported")
            # function definition or prototype
            if tok.kind == "id" and self.peek(1) is not None and self.peek(1).text in TYPE_WORDS:
                pass
            # look ahead for `TYPE name (`
            if (tok.text in TYPE_WORDS and self.peek(1) is not None
                    and self.peek(2) is not None and self.peek(2).text == "("):
                lines.extend(self.function())
                continue
            if tok.kind == "id" and self.peek(1) is not None and self.peek(1).text == "(":
                raise SyntaxError(f"{self.name}: shader without explicit return types is unsupported")
            raise SyntaxError(f"{self.name}: unexpected top-level token {tok.text!r}")
        return lines

    def declaration(self, top_level: bool = False) -> str:
        """`TYPE a = x, b = y` -> assignments. Returns the emitted Python."""
        type_word = self.take().text
        parts: list[str] = []
        while True:
            name_tok = self.take()
            if name_tok.kind != "id":
                raise SyntaxError(f"{self.name}: expected a name, got {name_tok.text!r}")
            name = name_tok.text
            if self.at("["):
                raise SyntaxError(f"{self.name}: arrays are not supported ({name})")
            if self.at("="):
                self.take()
                parts.append(f"{name} = {self.expression()}")
            else:
                zero = {"float": "F32(0.0)", "int": "0", "bool": "False"}.get(type_word)
                parts.append(f"{name} = {zero if zero else f'vec{type_word[-1]}(0.0)'}")
            if self.at(","):
                self.take()
                continue
            break
        self.take(";")
        return "; ".join(parts)

    def function(self) -> list[str]:
        self.take()             # return type
        name = self.take().text
        self.take("(")
        params: list[str] = []
        inouts: list[str] = []
        while not self.at(")"):
            is_inout = False
            if self.at("inout") or self.at("out") or self.at("in"):
                is_inout = self.take().text in ("inout", "out")
            self.take()          # parameter type
            pname = self.take().text
            params.append(pname)
            if is_inout:
                inouts.append(pname)
            if self.at(","):
                self.take()
        self.take(")")
        if self.at(";"):        # prototype
            self.take(";")
            return []
        self.functions[name] = inouts

        body = self.block()
        head = f"def {name}({', '.join(params)}):"
        tail = [f"    return {', '.join(inouts)}"] if inouts else []
        return [head] + ["    " + line for line in body] + tail + [""]

    # -- statements
    def block(self) -> list[str]:
        self.take("{")
        out: list[str] = []
        while not self.at("}"):
            out.extend(self.statement())
        self.take("}")
        return out or ["pass"]

    def statement(self) -> list[str]:
        tok = self.peek()
        assert tok is not None
        if tok.text == "{":
            return self.block()
        if tok.text == "if":
            self.take()
            self.take("(")
            cond = self.expression()
            self.take(")")
            out = [f"if {cond}:"]
            body = self.statement()
            out += ["    " + line for line in body]
            if self.at("else"):
                self.take()
                out.append("else:")
                out += ["    " + line for line in self.statement()]
            return out
        if tok.text == "for":
            return self.for_loop()
        if tok.text == "return":
            self.take()
            if self.at(";"):
                self.take(";")
                return ["return"]
            expr = self.expression()
            self.take(";")
            return [f"return {expr}"]
        if tok.text in ("break", "continue"):
            self.take()
            self.take(";")
            return [tok.text]
        if tok.text == "const":
            self.take()
            return [self.declaration()]
        if tok.text in TYPE_WORDS:
            return [self.declaration()]
        if tok.text == ";":
            self.take()
            return ["pass"]
        return [self.expression_statement()]

    def for_loop(self) -> list[str]:
        """A GLSL for-loop, unrolled into an equivalent while-loop.

        Emitting `while` rather than `for x in range(...)` keeps non-constant bounds and compound
        steps working, and `break`/`continue` keep their meaning.
        """
        self.take("for")
        self.take("(")
        init: list[str] = []
        if not self.at(";"):
            if self.peek() is not None and self.peek().text in TYPE_WORDS:
                init = [self.declaration().rstrip(";")]
            else:
                init = [self.expression_statement().rstrip(";")]
        else:
            self.take(";")
        cond = "True" if self.at(";") else self.expression()
        self.take(";")
        step = "" if self.at(")") else self.expression()
        # `x++` as a for-step: postfix increment is only ever used here, where its value is
        # discarded, so it can become a plain increment.
        if self.at("++") or self.at("--"):
            op = self.take().text
            step = f"{_as_lvalue(step)} {op[0]}= 1"
        self.take(")")
        body = self.statement()

        # `continue` in a for-loop runs the step before jumping. In a while-loop it would skip the
        # step and spin forever, so each `continue` is rewritten as "step, then continue".
        if step:
            rewritten: list[str] = []
            for line in body:
                if line.strip() == "continue":
                    indent = line[: len(line) - len(line.lstrip())]
                    rewritten.append(f"{indent}{step}")
                    # Marked so an enclosing loop does not also rewrite it — without the marker,
                    # each nesting level appends its own counter and the loop advances by three.
                    rewritten.append(f"{indent}continue  # stepped")
                else:
                    rewritten.append(line)
            body = rewritten

        out = list(init)
        out.append(f"while {cond}:")
        out += ["    " + line for line in body]
        if step:
            out.append(f"    {step}")
        out.append("    pass")
        return out

    ASSIGN_OPS = ("=", "+=", "-=", "*=", "/=", "%=")

    def expression_statement(self) -> str:
        # An inout call is a statement in GLSL: `f(a, b);` means `a, b = f(a, b)` in Python.
        tok = self.peek()
        if (tok is not None and tok.kind == "id"
                and tok.text in self.functions and self.functions[tok.text]
                and self.at("(", 1)):
            name = self.take().text
            self.take("(")
            args: list[str] = []
            while not self.at(")"):
                args.append(self.expression())
                if self.at(","):
                    self.take()
            self.take(")")
            self.take(";")
            targets = ", ".join(self.functions[name])
            return f"{targets} = {name}({', '.join(args)})"

        expr = self.expression()
        tok = self.peek()
        if tok is not None and tok.text in self.ASSIGN_OPS:
            self.take()
            rhs = self.expression()
            self.take(";")
            return f"{_as_lvalue(expr)} {tok.text} {rhs}"
        self.take(";")
        return expr

    # -- expressions
    def expression(self) -> str:
        return self.ternary()

    def ternary(self) -> str:
        cond = self.binary(0)
        if self.at("?"):
            self.take("?")
            a = self.expression()
            self.take(":")
            b = self.ternary()
            return f"_tern({cond}, {a}, {b})"
        return cond

    PRECEDENCE = [
        ("||",),
        ("&&",),
        ("==", "!="),
        ("<", ">", "<=", ">="),
        ("+", "-"),
        ("*", "/", "%"),
    ]

    def binary(self, level: int) -> str:
        if level >= len(self.PRECEDENCE):
            return self.unary()
        left = self.binary(level + 1)
        while True:
            tok = self.peek()
            if tok is None or tok.text not in self.PRECEDENCE[level]:
                return left
            op = self.take().text
            right = self.binary(level + 1)
            if op == "&&":
                left = f"_and({left}, {right})"
            elif op == "||":
                left = f"_or({left}, {right})"
            elif op == "==":
                left = f"({left} == {right})"
            elif op == "!=":
                left = f"({left} != {right})"
            elif op == "%":
                left = f"({left} \\ {right})" if False else f"np.fmod({left}, {right})"
            else:
                left = f"({left} {op} {right})"

    def unary(self) -> str:
        tok = self.peek()
        assert tok is not None
        if tok.text in ("-", "+"):
            self.take()
            inner = self.unary()
            return f"(-{inner})" if tok.text == "-" else inner
        if tok.text == "!":
            self.take()
            return f"_not({self.unary()})"
        if tok.text in ("++", "--"):
            raise SyntaxError(f"{self.name}: prefix increment is not supported")
        return self.postfix()

    def postfix(self) -> str:
        expr = self.primary()
        while True:
            if self.at("."):
                self.take()
                field = self.take()
                if not re.fullmatch(r"[xyzwrgb a]{1,4}".replace(" ", ""), field.text):
                    raise SyntaxError(f"{self.name}: unsupported member .{field.text}")
                expr = f'_sw({expr}, "{field.text}")'
            elif self.at("["):
                self.take()
                idx = self.expression()
                self.take("]")
                expr = f"({expr})[{idx}]"
            else:
                return expr

    def primary(self) -> str:
        tok = self.take()
        if tok.kind == "num":
            text = tok.text
            if "." in text or "e" in text or "E" in text:
                return f"F32({text})"
            return text
        if tok.kind == "id":
            if tok.text in ("true", "false"):
                return tok.text.capitalize()
            if self.at("("):
                return self.call(tok.text)
            return tok.text
        if tok.text == "(":
            inner = self.expression()
            self.take(")")
            return f"({inner})"
        raise SyntaxError(f"{self.name}: unexpected token {tok.text!r}")

    def call(self, name: str) -> str:
        self.take("(")
        args: list[str] = []
        while not self.at(")"):
            args.append(self.expression())
            if self.at(","):
                self.take()
        self.take(")")
        joined = ", ".join(args)
        if name in self.functions and self.functions[name]:
            # An inout call must be a whole statement; rebinding here would be wrong inside an
            # expression, so refuse rather than silently return a tuple.
            raise SyntaxError(
                f"{self.name}: {name}() has inout parameters and must be called as a statement"
            )
        return f"{name}({joined})"


# ------------------------------------------------------------------ execution

class Shader:
    """A translated shader with its uniforms and textures, runnable per pixel."""

    def __init__(self, source: str, name: str = "shader"):
        self.name = name
        self.uniforms: dict[str, object] = {}
        self.textures: dict[str, np.ndarray] = {}
        self.python = self._translate(source)
        self._fn: Callable[[int, int], np.ndarray] | None = None

    def _translate(self, source: str) -> str:
        parser = Parser(tokenize(source, self.name), self.name)
        body = parser.parse()
        # inout calls appear as statements: `f(a, b);` -> `a, b = f(a, b)`
        fixed: list[str] = []
        for line in body:
            m = re.fullmatch(r"\s*(\w+)\((.*)\)\s*", line)
            if m and m.group(1) in parser.functions and parser.functions[m.group(1)]:
                targets = ", ".join(parser.functions[m.group(1)])
                fixed.append(f"{targets} = {line.strip()}")
            else:
                fixed.append(line)
        return "\n".join(fixed)

    def bind(self, table: dict[str, np.ndarray]) -> None:
        """Route sampler uniforms to images: `{"uPrev": prev_img, "uCur": cur_img}`.

        texture2D receives the sampler uniform's *value*, so the uniform must be set to the key.
        """
        self._dispatch = table

    def compile(self, size: tuple[int, int]) -> None:
        width, height = size
        env: dict[str, object] = dict(BUILTINS)
        env["np"] = np
        env["F32"] = F32

        # Samplers are routed either by bind() — keyed on the sampler uniform's value — or, for the
        # common single-image case, straight to the one texture that was registered.
        dispatch = getattr(self, "_dispatch", {})
        if not dispatch and not self.textures:
            raise ValueError(f"{self.name}: no texture bound")
        only_image = next(iter(self.textures.values()), None)

        def texture2D(tex, uv):
            # A single bound texture is used for every sampler, which covers the shaders that read
            # one image. A shader reading several must bind them by calling `bind(name -> image)`
            # and dispatch on the sampler uniform's value; see bind() below.
            img = texture_table.get(str(tex), only_image)
            h, w = img.shape[0], img.shape[1]
            x = int(np.floor(float(uv[0]) * w))
            y = int(np.floor(float(uv[1]) * h))
            return img[max(0, min(h - 1, y)), max(0, min(w - 1, x))].astype(F32)

        texture_table = dispatch
        env["texture2D"] = texture2D
        env.update(self.uniforms)
        # `gl_FragColor` is written inside main(), which would make it a local of main. Make it a
        # global so __run can read it back.
        self.python = self.python.replace(
            "def main():", "def main():\n    global gl_FragColor", 1
        )

        driver = (
            "def __run(px, py, W, H):\n"
            "    global vUv, gl_FragColor\n"
            "    vUv = vec2((px + F32(0.5)) / F32(W), (py + F32(0.5)) / F32(H))\n"
            "    gl_FragColor = None\n"
            "    main()\n"
            "    return gl_FragColor\n"
        )
        # One namespace for globals and locals, so the translated functions can see each other and
        # `__run` can see them.
        exec(compile(self.python + "\n" + driver, f"<{self.name}>", "exec"), env)  # noqa: S102
        run = env["__run"]
        self._fn = lambda px, py: run(px, py, width, height)  # type: ignore[operator]

    def render(self, size: tuple[int, int]) -> np.ndarray:
        width, height = size
        out = np.zeros((height, width, 3), dtype=F32)
        for py in range(height):
            for px in range(width):
                c = self._fn(px, py)  # type: ignore[misc]
                out[py, px] = (float(c[0]), float(c[1]), float(c[2]))
        return out
