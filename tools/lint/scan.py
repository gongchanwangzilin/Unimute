#!/usr/bin/env python3
"""Uniform static scanner for the "silently did nothing" defect classes in unimute.

The Java ``staticCheck`` gate (``dev.unimute.check``) finds these defects one rule at a time,
on one syntax tree, and every new rule costs a full Java rewrite. This scanner is the second,
independently extensible gate: same defect classes, expressed as small Python predicates over
one shared structural model of each Java file. A new rule is one function plus one registration
line, and the rule registry rejects duplicate ids so a rule can never be silently shadowed.

Usage (from the repository root)::

    python tools/lint/scan.py                 # scans src/main/java
    python tools/lint/scan.py src/main/java src/test/java
    python tools/lint/scan.py --json src/main/java
    python tools/lint/scan.py --self-test     # proves each rule fires and each legit form stays quiet

Exit codes: 0 no error findings, 1 at least one error finding, 2 the scan itself failed
(no input files, unparsable source, bad arguments). Hints never fail the gate unless
``--strict-hints`` is given. "No files scanned" is never a pass: the summary always prints the
file count, the rule count and every rule's finding count, including zeros.

There is deliberately **no** comment-based "ignore this site" mechanism. A construct that is
legitimately fine is recognised by the rule that would otherwise flag it, and the reason is written
in that rule's docstring. The one exemption route is the repository's own ``@ExplicitAbstain``, and
it is deliberately expensive to use: the site is still printed (labelled ``[abstained CLS-xxx]``),
its number is reported separately from the counted findings, its clause id must exist in
``contracts/clauses.json``, and its reason must state what stops the fix rather than when it will
happen — a placeholder reason or an unregistered clause keeps the site counted and raises
``ABSTAIN-CREDENTIAL`` at the annotation. The previous round found twenty ``@ExplicitAbstain``
annotations used to turn real defects green, which is why the credential is checked and not trusted.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path
from datetime import date
from typing import Callable, Dict, Iterable, Iterator, List, Optional, Sequence, Set, Tuple

# --------------------------------------------------------------------------------------
# Lexer
# --------------------------------------------------------------------------------------

IDENT_START = set("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_$")
IDENT_PART = IDENT_START | set("0123456789")
DIGITS = set("0123456789")


@dataclass(frozen=True)
class Token:
    kind: str  # 'id' | 'num' | 'str' | 'char' | 'op'
    text: str
    line: int
    column: int
    index: int


class ScanError(Exception):
    """The scanner refuses to guess: an unreadable or unparsable file aborts the run."""


def tokenize(source: str, path: str) -> List[Token]:
    tokens: List[Token] = []
    i = 0
    line = 1
    column = 1
    n = len(source)

    def emit(kind: str, text: str, start_line: int, start_column: int) -> None:
        tokens.append(Token(kind, text, start_line, start_column, len(tokens)))

    while i < n:
        ch = source[i]
        if ch == "\n":
            line += 1
            column = 1
            i += 1
            continue
        if ch in " \t\r\f\v":
            column += 1
            i += 1
            continue
        # Comments are structure, not content: drop them but keep line numbering honest.
        if ch == "/" and i + 1 < n and source[i + 1] == "/":
            while i < n and source[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "*":
            start_line = line
            i += 2
            column += 2
            while i < n and not (source[i] == "*" and i + 1 < n and source[i + 1] == "/"):
                if source[i] == "\n":
                    line += 1
                    column = 1
                else:
                    column += 1
                i += 1
            if i >= n:
                raise ScanError(f"{path}:{start_line}: unterminated block comment")
            i += 2
            column += 2
            continue
        # Text blocks (Java 15+) and ordinary string literals.
        if source.startswith('"""', i):
            start_line, start_column = line, column
            i += 3
            column += 3
            buf = []
            while i < n and not source.startswith('"""', i):
                if source[i] == "\n":
                    line += 1
                    column = 1
                else:
                    column += 1
                buf.append(source[i])
                i += 1
            if i >= n:
                raise ScanError(f"{path}:{start_line}: unterminated text block")
            i += 3
            column += 3
            emit("str", "".join(buf), start_line, start_column)
            continue
        if ch == '"':
            start_line, start_column = line, column
            i += 1
            column += 1
            buf = []
            while i < n and source[i] != '"':
                if source[i] == "\\" and i + 1 < n:
                    buf.append(source[i + 1])
                    i += 2
                    column += 2
                    continue
                if source[i] == "\n":
                    raise ScanError(f"{path}:{start_line}: newline in string literal")
                buf.append(source[i])
                i += 1
                column += 1
            if i >= n:
                raise ScanError(f"{path}:{start_line}: unterminated string literal")
            i += 1
            column += 1
            emit("str", "".join(buf), start_line, start_column)
            continue
        if ch == "'":
            start_line, start_column = line, column
            i += 1
            column += 1
            buf = []
            while i < n and source[i] != "'":
                if source[i] == "\\" and i + 1 < n:
                    buf.append(source[i + 1])
                    i += 2
                    column += 2
                    continue
                buf.append(source[i])
                i += 1
                column += 1
            if i >= n:
                raise ScanError(f"{path}:{start_line}: unterminated char literal")
            i += 1
            column += 1
            emit("char", "".join(buf), start_line, start_column)
            continue
        if ch in IDENT_START:
            start_line, start_column = line, column
            j = i
            while j < n and source[j] in IDENT_PART:
                j += 1
            emit("id", source[i:j], start_line, start_column)
            column += j - i
            i = j
            continue
        if ch in DIGITS:
            start_line, start_column = line, column
            j = i
            while j < n and (source[j] in IDENT_PART or source[j] == "."):
                # Do not swallow `1.foo`-style member access on a numeric literal.
                if source[j] == "." and (j + 1 >= n or source[j + 1] not in DIGITS):
                    break
                j += 1
            emit("num", source[i:j], start_line, start_column)
            column += j - i
            i = j
            continue
        emit("op", ch, line, column)
        column += 1
        i += 1
    return tokens


# --------------------------------------------------------------------------------------
# Structural model
# --------------------------------------------------------------------------------------

CONTROL_KEYWORDS = {
    "if",
    "for",
    "while",
    "do",
    "switch",
    "try",
    "catch",
    "finally",
    "synchronized",
    "else",
    "return",
    "throw",
    "case",
    "default",
    "new",
    "assert",
}
CLASS_KEYWORDS = {"class", "interface", "enum", "record"}


@dataclass
class Node:
    kind: str  # block|if|for|while|do|try|catch|switch|return|throw|continue|break|raw|method|class|case
    start: int  # first token index (inclusive)
    end: int  # last token index (inclusive)
    cond: Optional[Tuple[int, int]] = None  # condition / header token range
    body: Optional["Node"] = None
    orelse: Optional["Node"] = None
    catches: List["Node"] = field(default_factory=list)
    finally_body: Optional["Node"] = None
    children: List["Node"] = field(default_factory=list)
    name: str = ""


class JavaFile:
    """One parsed Java source file: tokens, brace/paren matching, statement tree, helpers."""

    def __init__(self, path: str, source: str, clause_ids: Optional[Set[str]] = None) -> None:
        self.path = path
        self.source = source
        # Clause ids registered in contracts/clauses.json, or None when that registry is not
        # reachable from the scanned path (in which case the id is not verified against it).
        self.clause_ids = clause_ids
        self.tokens: List[Token] = tokenize(source, path)
        self.match: dict[int, int] = {}
        self._build_matches()
        # Keyword tokens that belong to a construct already parsed under another kind: the
        # `while` of a `do ... while (...)` is part of the `do` node, not a second loop.
        self.consumed_keywords: set = set()
        self.statements: List[Node] = self._parse(0, len(self.tokens))
        self.methods_by_name: dict[str, List[Node]] = {}
        for node in self.walk():
            if node.kind == "method":
                self.methods_by_name.setdefault(node.name, []).append(node)
        self.parent_of: dict[int, Node] = {}
        for node in self.walk():
            for child in self._children(node):
                self.parent_of[id(child)] = node
        self.structure = self._structure_counts()
        self._verify_coverage()

    # -- structure ---------------------------------------------------------------------

    STRUCTURES = ("catch", "return", "continue", "throw", "if", "for", "while", "try")

    def _structure_counts(self) -> dict:
        """How many control structures this file actually contains, counted two ways."""
        keywords: dict = {kind: 0 for kind in self.STRUCTURES}
        for token in self.tokens:
            if token.kind == "id" and token.text in keywords and token.index not in self.consumed_keywords:
                keywords[token.text] += 1
        parsed: dict = {kind: 0 for kind in self.STRUCTURES}
        for node in self.walk():
            if node.kind in parsed:
                parsed[node.kind] += 1
        return {kind: (keywords[kind], parsed[kind]) for kind in self.STRUCTURES}

    def _verify_coverage(self) -> None:
        """A structure the parser did not turn into a node is a blind spot, and blindness fails loudly.

        Every rule in this file is a predicate over nodes. If the parser mis-reads a construct and
        silently drops its body, a swallowed catch inside it becomes invisible while the summary
        still says "0 findings" -- the exact failure mode this whole tool exists to prevent. So the
        parser counts keywords independently (``catch``/``return``/``continue``/``throw``/``if``/
        ``for``/``while``/``try``) and refuses to continue when the node count disagrees. A mismatch
        is a scanner bug, not a source defect: it exits 2 instead of pretending the file is clean.
        """
        for kind, (keywords, nodes) in self.structure.items():
            if keywords != nodes:
                raise ScanError(
                    f"{self.path}: parser blindness: {keywords} '{kind}' keyword(s) but {nodes} "
                    f"'{kind}' node(s); refusing to report a clean result over unparsed code"
                )

    def _build_matches(self) -> None:
        stack: List[Tuple[str, int]] = []
        pairs = {")": "(", "]": "[", "}": "{"}
        for token in self.tokens:
            if token.kind != "op":
                continue
            if token.text in ("(", "[", "{"):
                stack.append((token.text, token.index))
            elif token.text in (")", "]", "}"):
                if not stack:
                    raise ScanError(f"{self.path}:{token.line}: unbalanced '{token.text}'")
                opener, opener_index = stack.pop()
                if opener != pairs[token.text]:
                    raise ScanError(
                        f"{self.path}:{token.line}: '{token.text}' closes '{opener}' opened at line "
                        f"{self.tokens[opener_index].line}"
                    )
                self.match[opener_index] = token.index
                self.match[token.index] = opener_index
        if stack:
            opener, opener_index = stack[-1]
            raise ScanError(
                f"{self.path}:{self.tokens[opener_index].line}: unclosed '{opener}'"
            )

    def _arrow_at(self, index: int) -> bool:
        """Java's arrow token is two characters in the lexer ('-' then '>')."""
        return (
            self.text_at(index) == "-"
            and self.text_at(index + 1) == ">"
            and self.text_at(index - 1) != "-"
        )

    def text_at(self, index: int) -> str:
        if 0 <= index < len(self.tokens):
            return self.tokens[index].text
        return ""

    def text(self, span: Optional[Tuple[int, int]] | Optional[Node]) -> str:
        if span is None:
            return ""
        if isinstance(span, Node):
            lo, hi = span.start, span.end
        else:
            lo, hi = span
        parts: List[str] = []
        for index in range(lo, min(hi, len(self.tokens) - 1) + 1):
            token = self.tokens[index]
            if parts and token.kind in ("id", "num"):
                parts.append(" ")
            parts.append(token.text)
        return "".join(parts)

    def flat(self, span: Optional[Tuple[int, int]] | Optional[Node]) -> str:
        """Tokens glued together with no separators, for predicate regexes over punctuation."""
        if span is None:
            return ""
        if isinstance(span, Node):
            lo, hi = span.start, span.end
        else:
            lo, hi = span
        return "".join(self.tokens[i].text for i in range(lo, min(hi, len(self.tokens) - 1) + 1))

    def _children(self, node: Node) -> List[Node]:
        result = list(node.children)
        if node.body is not None:
            result.append(node.body)
        if node.orelse is not None:
            result.append(node.orelse)
        result.extend(node.catches)
        if node.finally_body is not None:
            result.append(node.finally_body)
        return result

    def walk(self, roots: Optional[Iterable[Node]] = None) -> Iterator[Node]:
        for node in self.statements if roots is None else roots:
            yield from self._walk_node(node)

    def _walk_node(self, node: Node) -> Iterator[Node]:
        yield node
        for child in self._children(node):
            yield from self._walk_node(child)

    # -- parsing -----------------------------------------------------------------------

    def _block(self, open_index: int, close_index: int) -> Node:
        return Node(
            kind="block",
            start=open_index,
            end=close_index,
            children=self._parse(open_index + 1, close_index),
        )

    def _parse(self, lo: int, hi: int) -> List[Node]:
        nodes: List[Node] = []
        index = lo
        while index < hi:
            node, next_index = self._statement(index, hi)
            if next_index <= index:
                raise ScanError(
                    f"{self.path}:{self.tokens[index].line}: parser made no progress at token "
                    f"'{self.tokens[index].text}'"
                )
            nodes.append(node)
            index = next_index
        return nodes

    def _semicolon_after(self, index: int, hi: int) -> int:
        cursor = index
        while cursor < hi:
            token = self.tokens[cursor]
            text = token.text
            if token.kind == "op" and text in ("(", "[", "{"):
                cursor = self.match[cursor] + 1
                continue
            if text == ";":
                return cursor
            cursor += 1
        raise ScanError(f"{self.path}:{self.tokens[index].line}: statement without terminator")

    def _statement(self, index: int, hi: int) -> Tuple[Node, int]:
        token = self.tokens[index]
        text = token.text

        if text == "{":
            close = self.match[index]
            return self._block(index, close), close + 1

        if text == ";":
            return Node("raw", index, index), index + 1

        if (
            token.kind == "id"
            and self.text_at(index + 1) == ":"
            and self.text_at(index + 2)
            in ("for", "while", "do", "switch", "if", "try", "synchronized", "{")
        ):
            # A labelled statement: `outer: for (...) { ... }`. Parse the statement, keep the label.
            labelled, cursor = self._statement(index + 2, hi)
            labelled.start = index
            return labelled, cursor

        if text == "@" and self.text_at(index + 1) != "interface":
            # An annotation prefix belongs to the declaration after it: parse that declaration and
            # then widen the node so the prefix stays inside its range. Without this, a declaration
            # that starts with `@` is unrecognised, falls through to `_raw`, and the raw span runs
            # on into the following members — which is how one annotated method's annotation used
            # to cover an unannotated method below it.
            prefix_end = self._annotation_end(index, hi)
            if prefix_end is not None and index < prefix_end < hi:
                declared, cursor = self._statement(prefix_end, hi)
                if declared.start == prefix_end:
                    declared.start = index
                    return declared, cursor

        is_case_label = text == "case" or (
            text == "default" and (self.text_at(index + 1) == ":" or self._arrow_at(index + 1))
        )
        if is_case_label and token.kind == "id":
            cursor = index + 1
            while cursor < hi:
                if self.tokens[cursor].text == ":":
                    return Node("case", index, cursor), cursor + 1
                if self._arrow_at(cursor):
                    return Node("case", index, cursor + 1), cursor + 2
                if self.tokens[cursor].kind == "op" and self.tokens[cursor].text in ("(", "[", "{"):
                    cursor = self.match[cursor] + 1
                else:
                    cursor += 1
            return Node("case", index, hi - 1), hi

        if text == "if":
            condition_open = index + 1
            condition_close = self.match[condition_open]
            then_node, cursor = self._statement(condition_close + 1, hi)
            else_node = None
            if cursor < hi and self.tokens[cursor].text == "else":
                else_node, cursor = self._statement(cursor + 1, hi)
            return (
                Node(
                    "if",
                    index,
                    max(then_node.end, else_node.end if else_node else then_node.end),
                    cond=(condition_open + 1, condition_close - 1),
                    body=then_node,
                    orelse=else_node,
                ),
                cursor,
            )

        if text in ("for", "while"):
            header_open = index + 1
            if self.text_at(header_open) != "(":
                raise ScanError(f"{self.path}:{token.line}: '{text}' without a header")
            header_close = self.match[header_open]
            body, cursor = self._statement(header_close + 1, hi)
            return (
                Node(
                    "for" if text == "for" else "while",
                    index,
                    body.end,
                    cond=(header_open + 1, header_close - 1),
                    body=body,
                ),
                cursor,
            )

        if text == "do":
            body, cursor = self._statement(index + 1, hi)
            if cursor >= hi or self.tokens[cursor].text != "while":
                raise ScanError(f"{self.path}:{token.line}: 'do' without 'while'")
            self.consumed_keywords.add(cursor)
            header_open = cursor + 1
            header_close = self.match[header_open]
            end = self._semicolon_after(header_close, hi)
            return (
                Node(
                    "do",
                    index,
                    end,
                    cond=(header_open + 1, header_close - 1),
                    body=body,
                ),
                end + 1,
            )

        if text == "try":
            after_try = index + 1
            if self.text_at(after_try) == "(":
                # try-with-resources: the resource list is a header, not the body.
                after_try = self.match[after_try] + 1
            body, cursor = self._statement(after_try, hi)
            catches: List[Node] = []
            finally_body = None
            while cursor < hi and self.tokens[cursor].text == "catch":
                keyword = cursor
                parameter_open = cursor + 1
                parameter_close = self.match[parameter_open]
                catch_body, cursor = self._statement(parameter_close + 1, hi)
                catches.append(
                    Node(
                        "catch",
                        keyword,
                        catch_body.end,
                        cond=(parameter_open + 1, parameter_close - 1),
                        body=catch_body,
                    )
                )
            if cursor < hi and self.tokens[cursor].text == "finally":
                finally_body, cursor = self._statement(cursor + 1, hi)
            tail = [body.end] + [catches_node.end for catches_node in catches]
            if finally_body is not None:
                tail.append(finally_body.end)
            return (
                Node(
                    "try",
                    index,
                    max(tail),
                    body=body,
                    catches=catches,
                    finally_body=finally_body,
                ),
                cursor,
            )

        if text == "switch":
            header_open = index + 1
            header_close = self.match[header_open]
            body, cursor = self._statement(header_close + 1, hi)
            return (
                Node(
                    "switch",
                    index,
                    body.end,
                    cond=(header_open + 1, header_close - 1),
                    body=body,
                ),
                cursor,
            )

        if text == "synchronized":
            header_open = index + 1
            header_close = self.match[header_open]
            body, cursor = self._statement(header_close + 1, hi)
            return (
                Node(
                    "synchronized",
                    index,
                    body.end,
                    cond=(header_open + 1, header_close - 1),
                    body=body,
                ),
                cursor,
            )

        if text in ("return", "throw", "continue", "break", "yield"):
            terminate = self._semicolon_after(index, hi)
            kind = {"return": "return", "throw": "throw", "continue": "continue", "break": "break"}.get(
                text, "raw"
            )
            # A `return switch (...) { ... }` or `throw` with a lambda carries real bodies inside.
            children = [self._block(opener, closer) for opener, closer in self._brace_pairs(index, terminate)]
            return Node(kind, index, terminate, children=children), terminate + 1

        if text in ("else",):
            raise ScanError(f"{self.path}:{token.line}: stray 'else'")

        class_index = self._class_keyword(index, hi)
        if class_index is not None:
            open_index = self._next_open_brace(class_index, hi)
            close_index = self.match[open_index]
            return (
                Node(
                    "class",
                    index,
                    close_index,
                    children=self._parse(open_index + 1, close_index),
                ),
                close_index + 1,
            )

        method = self._method(index, hi)
        if method is not None:
            return method

        return self._raw(index, hi)

    def _annotation_end(self, index: int, hi: int) -> Optional[int]:
        """Index just past one annotation (`@Name`, `@a.b.C(...)`) that starts at `index`."""
        cursor = index + 1
        if cursor >= hi or self.tokens[cursor].kind != "id":
            return None
        cursor += 1
        while (
            cursor + 1 < hi
            and self.tokens[cursor].text == "."
            and self.tokens[cursor + 1].kind == "id"
        ):
            cursor += 2
        if cursor < hi and self.tokens[cursor].kind == "op" and self.tokens[cursor].text == "(":
            cursor = self.match[cursor] + 1
        return cursor

    def _class_keyword(self, index: int, hi: int) -> Optional[int]:
        cursor = index
        while cursor < hi:
            token = self.tokens[cursor]
            text = token.text
            if text == "@" and self.text_at(cursor + 1) == "interface":
                return cursor + 1
            if token.kind == "id" and text in CLASS_KEYWORDS:
                previous = self.text_at(cursor - 1)
                following = self.text_at(cursor + 1)
                # `cache.record(...)` and `Foo.class` are identifiers, not declarations.
                declaration_position = previous not in (".", "new", "=", "(", ",", "!", "return", "||", "&&")
                declaration_follow = following not in ("(", ".", ";", ")", ",", "=")
                if declaration_position and declaration_follow:
                    return cursor
            if text in ("(", "=", ";", "{", ")", "[", "}", "->", "."):
                return None
            cursor += 1
        return None

    def _next_open_brace(self, index: int, hi: int) -> int:
        cursor = index
        while cursor < hi:
            text = self.tokens[cursor].text
            if text == "{":
                return cursor
            if text in ("(", "["):
                cursor = self.match[cursor] + 1
                continue
            if text == ";":
                break
            cursor += 1
        raise ScanError(f"{self.path}:{self.tokens[index].line}: type declaration without a body")

    def _method(self, index: int, hi: int) -> Optional[Tuple[Node, int]]:
        cursor = index
        while cursor < hi:
            text = self.tokens[cursor].text
            if text in (";", "=", "{", "->"):
                return None
            if text == "(" and self.tokens[cursor].kind == "op":
                break
            if self.tokens[cursor].kind == "op" and text in ("(", "["):
                cursor = self.match[cursor] + 1
                continue
            cursor += 1
        else:
            return None
        if cursor >= hi or cursor == index:
            return None
        name_index = cursor - 1
        name_token = self.tokens[name_index]
        if name_token.kind != "id" or name_token.text in CONTROL_KEYWORDS or name_token.text in CLASS_KEYWORDS:
            return None
        if name_index == index:
            return None  # `call(...)` expression statement, not a declaration
        if self.text_at(name_index - 1) in (".", "new", "return", "throw", "=", "+", "-", "!", "&&", "||"):
            return None
        close = self.match[cursor]
        after = close + 1
        while after < hi and self.tokens[after].text == "throws":
            while after < hi and self.tokens[after].text not in ("{", ";"):
                if self.tokens[after].kind == "op" and self.tokens[after].text in ("(", "[", "{"):
                    after = self.match[after] + 1
                else:
                    after += 1
            break
        if after >= hi or self.tokens[after].text != "{":
            return None
        body_close = self.match[after]
        body = self._block(after, body_close)
        return (
            Node("method", index, body_close, body=body, name=name_token.text),
            body_close + 1,
        )

    def _raw(self, index: int, hi: int) -> Tuple[Node, int]:
        cursor = index
        end = None
        while cursor < hi:
            token = self.tokens[cursor]
            text = token.text
            if token.kind == "op" and text in ("(", "[", "{"):
                cursor = self.match[cursor] + 1
                continue
            if text == ";":
                end = cursor
                break
            if text == "}":
                end = cursor - 1
                break
            cursor += 1
        if end is None:
            end = hi - 1
        children = [self._block(opener, closer) for opener, closer in self._brace_pairs(index, end)]
        return Node("raw", index, end, children=children), max(end + 1, index + 1)

    def _brace_pairs(self, lo: int, hi: int) -> List[Tuple[int, int]]:
        """Outermost brace pairs inside a range.

        Lambda bodies, anonymous-class bodies and switch-expression bodies are real bodies, so
        every outermost pair is parsed — including the ones hidden inside a paren list or a
        ``return switch (...) {...}`` expression.
        """
        pairs: List[Tuple[int, int]] = []
        stack: List[int] = []
        for position in range(lo, min(hi, len(self.tokens) - 1) + 1):
            token = self.tokens[position]
            if token.kind != "op":
                continue
            if token.text == "{":
                stack.append(position)
            elif token.text == "}" and stack:
                opener = stack.pop()
                if not stack:
                    pairs.append((opener, position))
        return pairs

    # -- token queries -----------------------------------------------------------------

    def indices(self, node: Node | Tuple[int, int]) -> range:
        lo, hi = (node.start, node.end) if isinstance(node, Node) else node
        return range(lo, hi + 1)

    def has_word(self, node: Node | Tuple[int, int], word: str) -> bool:
        return any(
            self.tokens[i].kind == "id" and self.tokens[i].text == word for i in self.indices(node)
        )

    def calls(self, node: Node | Tuple[int, int]) -> List["Call"]:
        result: List[Call] = []
        lo, hi = (node.start, node.end) if isinstance(node, Node) else node
        for index in range(lo, hi):
            token = self.tokens[index]
            if token.kind != "id":
                continue
            qualified = self.text_at(index - 1) == "."
            if not qualified and (token.text in CONTROL_KEYWORDS or token.text in CLASS_KEYWORDS):
                continue
            if self.text_at(index + 1) != "(":
                continue
            if self.text_at(index - 1) == "new":
                continue
            receiver = ""
            if self.text_at(index - 1) == ".":
                receiver_parts = []
                back = index - 2
                while back >= lo and (self.tokens[back].kind == "id" or self.tokens[back].text == "."):
                    receiver_parts.append(self.tokens[back].text)
                    back -= 1
                receiver = "".join(reversed(receiver_parts))
            if index + 1 in self.match:
                close = self.match[index + 1]
            else:
                close = index + 1
            result.append(Call(token.text, receiver, index, (index + 2, close - 1)))
        return result

    def top_level(self, node: Node) -> List[Node]:
        if node.kind == "block":
            return node.children
        return [node]

    MIN_ABSTAIN_REASON = 12

    # Reasons that state no reason. An abstain is never a place to park a defect, and a floor of
    # twelve characters is satisfied by every one of these.
    PLACEHOLDER_REASONS = {
        "later",
        "todo",
        "to do",
        "to-do",
        "tbd",
        "fixme",
        "temporary",
        "temp",
        "for now",
        "not now",
        "skip",
        "skip for now",
        "ignore",
        "n/a",
        "na",
        "none",
        "hack",
        "workaround",
        "known",
        "accepted",
        "deferred",
        "postponed",
        "will fix",
        "will fix later",
        "to be done",
        "to be done later",
        "placeholder",
        "see above",
        "see below",
        "as is",
        "as-is",
        "临时",
        "待办",
        "以后",
        "稍后",
        "先这样",
        "暂不处理",
    }

    def _annotation_range(self, index: int) -> Tuple[int, int]:
        """The token range inside one annotation's parentheses, empty when it has none."""
        cursor = index + 1
        while cursor < len(self.tokens) and self.tokens[cursor].text != "(":
            if self.tokens[cursor].kind == "op" and self.tokens[cursor].text in (";", "{", "}"):
                return cursor, cursor
            cursor += 1
        if cursor >= len(self.tokens):
            return cursor, cursor
        return cursor + 1, self.match[cursor]

    def abstain_values(self, index: int) -> Tuple[str, str]:
        """(clause, reason) written on the annotation whose name token is at `index`."""
        clause = ""
        reason = ""
        lo, hi = self._annotation_range(index)
        cursor = lo
        while cursor < hi:
            token = self.tokens[cursor]
            if token.kind == "id" and self.text_at(cursor + 1) == "=" and cursor + 2 < hi:
                value = self.tokens[cursor + 2]
                if value.kind == "str":
                    if token.text == "clause":
                        clause = value.text
                    elif token.text == "reason":
                        reason = value.text
                cursor += 3
                continue
            cursor += 1
        return clause, reason

    def credential_rejection(self, clause: str, reason: str) -> str:
        """Why this (clause, reason) pair does not license an abstain; "" when it does.

        A credential needs a clause id, a registered clause id, and a reason that says what stops
        the code from doing better. The checks are mechanical so that "haven't got round to it"
        stays counted: a placeholder reason and an unregistered clause both fail here.
        """
        if not clause:
            return "no clause id: an abstain must cite the clause it is an exception to"
        if self.clause_ids is not None and clause not in self.clause_ids:
            return f"clause {clause} is not registered in contracts/clauses.json"
        text = " ".join(reason.lower().split()).strip(" .,:;!?。，、！")
        if len(reason.strip()) < self.MIN_ABSTAIN_REASON:
            return "the reason is too short to say what stops the code from doing better"
        if text in self.PLACEHOLDER_REASONS or text == clause.lower():
            return f"the reason '{reason.strip()}' states no reason"
        return ""

    def _declaration_prefix(self, declaration: Node) -> Tuple[int, int]:
        """Where this declaration's own annotations live: before its body, not inside it."""
        if declaration.kind == "method" and declaration.body is not None:
            return declaration.start, declaration.body.start
        if declaration.kind == "class" and declaration.children:
            return declaration.start, declaration.children[0].start
        return declaration.start, declaration.end + 1

    def abstain_clause(self, declaration: Node) -> str:
        """The clause cited by an @ExplicitAbstain on this declaration itself.

        Only the declaration's annotation prefix is read, so an annotation on the method above
        cannot exempt the method below, and one inside the body cannot exempt the whole method.
        An annotation whose credential does not hold is skipped rather than treated as the answer,
        so a broken annotation cannot shadow a valid one beside it; the site then stays counted and
        the ABSTAIN-CREDENTIAL rule reports the annotation itself.
        """
        lo, hi = self._declaration_prefix(declaration)
        for index in range(lo, min(hi, len(self.tokens))):
            token = self.tokens[index]
            if token.kind != "id" or not token.text.endswith("ExplicitAbstain"):
                continue
            clause, reason = self.abstain_values(index)
            if self.credential_rejection(clause, reason):
                continue
            return clause
        return ""

    def abstained_for(self, node: Node) -> str:
        """Walk the enclosing declarations for an @ExplicitAbstain that covers this site."""
        probe: Optional[Node] = node
        while probe is not None:
            if probe.kind in ("method", "class"):
                clause = self.abstain_clause(probe)
                if clause:
                    return clause
            probe = self.parent_of.get(id(probe))
        return ""

    def abstract_annotations(self) -> Iterator[Tuple[Token, str, str]]:
        """Every @ExplicitAbstain in this file: (name token, clause, rejection reason)."""
        for token in self.tokens:
            if token.kind != "id" or not token.text.endswith("ExplicitAbstain"):
                continue
            # The name may be qualified (`@dev.unimute.check.ExplicitAbstain`); the `@` sits before
            # the whole chain. Without walking back over it, the import line would look like a use.
            back = token.index - 1
            while back > 0 and self.text_at(back) == ".":
                back -= 2
            if self.text_at(back) != "@":
                continue
            clause, reason = self.abstain_values(token.index)
            yield token, clause, self.credential_rejection(clause, reason)

    def line_of(self, node: Node | Token | int) -> int:
        if isinstance(node, Token):
            return node.line
        index = node.start if isinstance(node, Node) else node
        return self.tokens[index].line

    def column_of(self, node: Node | Token | int) -> int:
        if isinstance(node, Token):
            return node.column
        index = node.start if isinstance(node, Node) else node
        return self.tokens[index].column


@dataclass(frozen=True)
class Call:
    name: str
    receiver: str
    index: int  # token index of the method name
    args: Tuple[int, int]  # token range of the argument list (exclusive of parens)


# --------------------------------------------------------------------------------------
# Shared predicates (the "legitimate forms" each rule recognises)
# --------------------------------------------------------------------------------------

SINK_NAMES = {
    "refuse",
    "emitRefusal",
    "reportDefect",
    "requirePresent",
    "failWith",
    "reject",
    "rejectArtifact",
    "reportRefusal",
    "recordGap",
    "requireNonNull",
}
REFUSAL_RECEIVERS = {"Refusals", "dev.unimute.failure.Refusals"}
LEDGER_MARKERS = ("ledger", "Ledger", "GAP_LEDGER", "gapLedger")
LOG_NAMES = {
    "print",
    "println",
    "printf",
    "format",
    "log",
    "info",
    "warn",
    "error",
    "debug",
    "trace",
    "fine",
    "finer",
    "finest",
    "severe",
    "warning",
}
# Typed absence (`Optional.empty()`) is the *correct* way to hand back "we could not determine
# it", so it is deliberately absent from this table: a guard or catch that returns an empty
# Optional carries the absence out, which is the fix this scanner asks for, not the defect.
EMPTY_COLLECTION_CALLS = {
    "Collections.emptyList",
    "Collections.emptySet",
    "Collections.emptyMap",
    "List.of",
    "Set.of",
    "Map.of",
    "Stream.empty",
}


def is_sink_name(name: str) -> bool:
    if name in SINK_NAMES:
        return True
    return name.startswith("refuse") and len(name) > len("refuse") and name[len("refuse")].isupper()


def is_sink_call(call: Call) -> bool:
    if call.receiver in REFUSAL_RECEIVERS:
        return True
    if is_sink_name(call.name):
        return True
    joined = f"{call.receiver}.{call.name}" if call.receiver else call.name
    return any(marker in joined for marker in LEDGER_MARKERS)


def is_log_call(call: Call) -> bool:
    if call.name in LOG_NAMES:
        return True
    lowered = (call.receiver + "." + call.name).lower()
    return any(lowered.endswith(suffix) for suffix in (".println", ".print", ".printf", ".log"))


def reports_failure(java: JavaFile, node: Node) -> bool:
    """A caught failure has a real exit route: a throw, or a call into a refusal/ledger sink.

    Deliberately syntactic, matching the Java gate's contract: the only audited exits are
    ``throw`` and a call whose name is a sink name or whose receiver is ``Refusals``. A call
    that merely appends to a local list (``recordDispatchFailure``) is **not** an exit route:
    nothing names a code and no operator ever reads that list. See SWALLOWED-CATCH.
    """
    if java.has_word(node, "throw"):
        return True
    return any(is_sink_call(call) for call in java.calls(node))


def restores_interrupt(java: JavaFile, node: Node) -> bool:
    lo, hi = node.start, node.end
    for index in range(lo, hi + 1):
        if java.tokens[index].text == "interrupt" and java.text_at(index + 1) == "(":
            window = [java.tokens[i].text for i in range(max(lo, index - 6), index)]
            if "currentThread" in window:
                return True
    return False


def empty_return_is_default(expression: List[Token]) -> bool:
    """``return null / false / 0 / "" / empty collection / orElse fallback`` — a non-answer."""
    if not expression:
        return True
    texts = [token.text for token in expression]
    if texts == ["null"] or texts == ["false"]:
        return True
    if len(texts) == 1 and expression[0].kind == "num":
        raw = texts[0].rstrip("lLfFdD")
        try:
            return float(raw) == 0.0
        except ValueError:
            return False
    if len(texts) == 1 and expression[0].kind == "str":
        return expression[0].text == ""
    joined = "".join(texts)
    if joined.endswith("()"):
        callee = joined[:-2]
        if callee in EMPTY_COLLECTION_CALLS or any(
            callee.endswith("." + entry) for entry in EMPTY_COLLECTION_CALLS
        ):
            return True
    if ".orElse(" in joined or ".orElseGet(" in joined or ".getOrDefault(" in joined:
        return True
    return False


def return_expressions(java: JavaFile, node: Node) -> List[Tuple[Node, List[Token]]]:
    result: List[Tuple[Node, List[Token]]] = []
    for inner in java.walk([node]):
        if inner.kind != "return":
            continue
        expression = [java.tokens[i] for i in range(inner.start + 1, inner.end)]
        result.append((inner, expression))
    return result


def silent_exit_kind(java: JavaFile, node: Node) -> Optional[str]:
    """Whether this branch is a single-statement silent exit (return default / continue / break)."""
    statements = java.top_level(node)
    if len(statements) != 1:
        return None
    statement = statements[0]
    if statement.kind == "return":
        expression = [java.tokens[i] for i in range(statement.start + 1, statement.end)]
        return "return" if empty_return_is_default(expression) else None
    if statement.kind == "continue":
        return "continue"
    if statement.kind == "break":
        return "break"
    return None


# --------------------------------------------------------------------------------------
# Rule registry
# --------------------------------------------------------------------------------------


@dataclass(frozen=True)
class Rule:
    rule_id: str
    severity: str  # 'error' | 'hint'
    title: str
    prevents: str
    correct_fix: str
    check: Callable[[object], Iterator["Finding"]]
    # Which pass runs this rule: "java" (src/**/*.java) or "script" (scripts/**, tools/**/*.sh|.ps1|.bat).
    # A rule is invoked only from its own pass, so one registry can hold both without a rule being
    # handed a file type its predicate cannot read.
    applies_to: str = "java"


RULES: List[Rule] = []


def rule(
    rule_id: str,
    severity: str,
    title: str,
    prevents: str,
    correct_fix: str,
    applies_to: str = "java",
):
    """Register one rule. Adding a rule is this decorator plus one function."""

    def register(check: Callable[[object], Iterator["Finding"]]):
        if any(existing.rule_id == rule_id for existing in RULES):
            raise ScanError(f"duplicate rule id {rule_id}")
        RULES.append(
            Rule(rule_id, severity, title, prevents, correct_fix, check, applies_to)
        )
        return check

    return register


@dataclass(frozen=True)
class Finding:
    path: str
    line: int
    column: int
    rule_id: str
    severity: str
    message: str
    # Clause id when the site is covered by an @ExplicitAbstain annotation. Such a finding is
    # still printed (so the surface stays visible) but is not counted and never fails the gate.
    abstained: str = ""


def finding(
    java: JavaFile, node: Node | Token, rule_id: str, message: str, abstained: str = ""
) -> Finding:
    severity = next(rule.severity for rule in RULES if rule.rule_id == rule_id)
    return Finding(
        java.path,
        java.line_of(node),
        java.column_of(node),
        rule_id,
        severity,
        message,
        abstained,
    )


# --------------------------------------------------------------------------------------
# Rules
# --------------------------------------------------------------------------------------


@rule(
    "SWALLOWED-CATCH",
    "error",
    "A catch block that neither rethrows nor hands the failure to a refusal sink or ledger.",
    prevents=(
        "The most expensive defect class in this repository: a caught exception turns "
        "'we refused with a code' into 'the process just ended quietly', or into a cheerful pass. "
        "Ten of the current findings are exactly this shape."
    ),
    correct_fix=(
        "Delete the catch if the failure can propagate; otherwise call a refuse*/reportDefect/"
        "Refusals sink (or record a ledger row that carries a code) inside the catch. "
        "Appending to a local list is not an exit route: HostEvents.recordDispatchFailure is "
        "flagged for that reason, and the owner commit 0bba3685a routed those sites through "
        "refuse* sinks rather than renaming them."
    ),
)
def check_swallowed_catch(java: JavaFile) -> Iterator[Finding]:
    """SWALLOWED-CATCH.

    Flags a ``catch`` whose body never rethrows and never calls a refusal/ledger sink, so the
    caught failure reaches no decision line and no code. The message names the shape that made
    it cheap to miss: an empty body, a body that only logs, a body that ends in return/continue,
    or a body that "handles" the failure without reporting it.

    Legitimate forms the rule recognises and stays quiet on:

    * the body (or a nested statement) throws — including a wrapping
      ``throw new IllegalStateException(..., cause)``;
    * the body calls a refusal sink: ``refuse*``, ``reportDefect``, ``failWith``,
      ``requirePresent``, ``reject*``, ``requireNonNull``, anything on ``Refusals``, or a call
      whose receiver/name carries a ledger marker (``ledger``/``GapLedger``);
    * the caught type is ``InterruptedException`` and the body restores the interrupt flag —
      that restoral is the contract for interruption, and INTERRUPT-DROPPED owns it instead.
      (This is why ``UnimuteEntry.leave`` is reported once, under INTERRUPT-DROPPED, not twice.)

    Files under the upstream compatibility-shim package prefixes are out of scope entirely, and
    the reason is structural: those files are ports of upstream classes whose failure handling is
    upstream's, and the crew rule says a shim returning null/false is upstream semantics, not our
    defect. The exemption is keyed on the directory, never on a comment, so it cannot be sprinkled
    onto individual sites — which is exactly the escape hatch this round removed.
    """
    for node in java.walk():
        if node.kind != "catch":
            continue
        caught = java.text(node.cond).strip()
        body = node.body
        if reports_failure(java, body):
            continue
        if "InterruptedException" in caught and restores_interrupt(java, body):
            continue
        statements = [inner for inner in java.top_level(body) if inner.kind != "case"]
        top_calls = _top_level_calls(java, body)
        if not statements:
            shape = "is empty"
        elif len(top_calls) == len(statements) and all(is_log_call(call) for call in top_calls):
            shape = "only logs"
        elif statements[-1].kind in ("return", "continue"):
            shape = "ends in " + statements[-1].kind
        else:
            shape = "handles the failure without reporting it"
        yield finding(
            java,
            node,
            "SWALLOWED-CATCH",
            f"catch ({caught}) {shape}: no throw, no refusal sink and no ledger row, so "
            f"the failure never reaches a decision line",
        )


def _top_level_calls(java: JavaFile, body: Node) -> List[Call]:
    calls: List[Call] = []
    for statement in java.top_level(body):
        if statement.kind != "raw":
            continue
        calls.extend(java.calls(statement))
    return calls


@rule(
    "INTERRUPT-DROPPED",
    "error",
    "A catch of InterruptedException that drops the interrupt flag.",
    prevents=(
        "Swallowing InterruptedException clears the thread's interrupt status, so the shutdown "
        "signal the caller sent is lost: a guard thread keeps waiting, or a worker keeps running "
        "after being told to stop. UnimuteEntry.leave's exit guard is exactly this shape today."
    ),
    correct_fix=(
        "Either rethrow (method declares InterruptedException) or restore the flag with "
        "Thread.currentThread().interrupt() before returning. If the interruption also means "
        "'refuse', hand it to a refusal sink after restoring the flag."
    ),
)
def check_interrupt_dropped(java: JavaFile) -> Iterator[Finding]:
    """INTERRUPT-DROPPED.

    Flags ``catch (InterruptedException e)`` (or a multi-catch containing it) whose body neither
    restores the interrupt flag nor rethrows nor refuses.

    Legitimate forms: the flag is restored anywhere in the body, the body throws, or the body
    calls a refusal sink — all three preserve the signal. ``Thread.sleep`` inside a try without a
    catch (propagating out) is not a catch and is not reported.
    """
    for node in java.walk():
        if node.kind != "catch":
            continue
        caught = java.text(node.cond)
        if "InterruptedException" not in caught:
            continue
        body = node.body
        if reports_failure(java, body) or restores_interrupt(java, body):
            continue
        yield finding(
            java,
            node,
            "INTERRUPT-DROPPED",
            f"catch ({caught.strip()}) neither restores the interrupt flag "
            f"(Thread.currentThread().interrupt()) nor rethrows: the shutdown signal is lost",
        )


@rule(
    "DEFAULT-AFTER-CATCH",
    "error",
    "A catch that returns a default value as if it were a real answer.",
    prevents=(
        "The caller cannot tell 'we could not determine it' from 'the answer is null/false/0'. "
        "This is how a refused lookup became a cheerful empty report."
    ),
    correct_fix=(
        "Return an explicit absence type (Optional.empty with a recorded reason, a sealed "
        "UNKNOWN, or a refusal row) instead of null/false/0/empty, or throw. A bare 'return;' in "
        "a void method counts as a default: it hands the caller nothing and says nothing."
    ),
)
def check_default_after_catch(java: JavaFile) -> Iterator[Finding]:
    """DEFAULT-AFTER-CATCH.

    Flags a ``catch`` whose body contains a ``return`` of a default value — ``null``, ``false``,
    ``0``, ``""``, an empty collection/``Optional.empty()``, an ``orElse``-style fallback, or a
    bare ``return;`` — and which does not rethrow or refuse.

    Legitimate form: the catch refuses first and returns a default only as an unreachable tail,
    and a catch that returns a value derived from the failure (a reason string, an error flag
    object) — the latter is not a default and is not reported.
    """
    for node in java.walk():
        if node.kind != "catch":
            continue
        body = node.body
        if reports_failure(java, body):
            continue
        defaults = [
            return_node
            for return_node, expression in return_expressions(java, body)
            if empty_return_is_default(expression)
        ]
        if not defaults:
            continue
        caught = java.text(node.cond).strip()
        yield finding(
            java,
            node,
            "DEFAULT-AFTER-CATCH",
            f"catch ({caught}) returns a default value as the answer: the caller cannot tell "
            f"'could not determine' from 'the answer is empty'",
        )


@rule(
    "SILENT-SKIP",
    "error",
    "A loop over artifacts/entries/members that skips one without recording anything.",
    prevents=(
        "A dropped artifact shrinks the denominator and the report looks better: 'skipped' "
        "becomes 'not in this run', and nobody can tell which mods were silently dropped."
    ),
    correct_fix=(
        "Record the skip where a human will read it: a ledger row with a code, a refusal, or a "
        "counter that appears in the summary. A branch that only logs and continues is still a "
        "silent skip — the log is not the ledger."
    ),
)
def check_silent_skip(java: JavaFile) -> Iterator[Finding]:
    """SILENT-SKIP.

    Flags two mechanical shapes:

    1. a ``continue`` inside a ``catch`` that sits in a loop: a failure drops one unit of work
       and nothing reaches the ledger; and
    2. a ``continue`` whose branch *only prints* (a log-only skip) in a loop over a collection
       named after units of work (artifact/mod/jar/member/declaration/candidate/target/gap) while
       the same loop body records items elsewhere: the log line is not the ledger, so the printed
       totals shrink with no row a report can be built from.

    Legitimate forms, and why the rule is this narrow: a filter branch
    (``if (!name.endsWith(".class")) continue;``) attempts no work on the element, so nothing was
    skipped; a branch that appends the item to a skip list, increments a counter or calls a
    ledger/refusal sink has recorded it. A loop whose body never records anything is not an
    accounting loop at all and is left alone, because flagging it would be noise, and noise is
    how a gate gets switched off.
    """
    unit_words = re.compile(r"artifact|mod|jar|member|declaration|candidate|target|gap", re.IGNORECASE)
    recorder_names = {"add", "addLast", "put", "increment", "count"}

    def records(calls: List[Call]) -> bool:
        return any(
            is_sink_call(call) or call.name in recorder_names or call.name.startswith("record")
            for call in calls
        )

    for loop in java.walk():
        if loop.kind not in ("for", "while", "do") or loop.body is None:
            continue
        header = java.text(loop.cond) if loop.cond else ""
        iterable_match = re.search(r":\s*([A-Za-z_$][\w$]*)", header) or re.search(
            r"([A-Za-z_$][\w$]*)\.(?:hasNext|next|iterator)", header
        )
        iterable = iterable_match.group(1) if iterable_match else ""
        names_units = bool(unit_words.search(iterable)) or bool(unit_words.search(header))
        records_somewhere = records(java.calls(loop.body))
        for inner in java.walk([loop.body]):
            if inner.kind != "continue":
                continue
            enclosing = java.parent_of.get(id(inner))
            while enclosing is not None and enclosing.kind not in ("for", "while", "do"):
                enclosing = java.parent_of.get(id(enclosing))
            if enclosing is not loop:
                continue
            parent = java.parent_of.get(id(inner))
            in_catch = False
            probe = parent
            while probe is not None:
                if probe.kind == "catch":
                    in_catch = True
                    break
                if probe.kind in ("method", "class") or probe is loop.body:
                    break
                probe = java.parent_of.get(id(probe))
            branch = parent if parent is not None else inner
            branch_calls = java.calls(branch)
            if records(branch_calls):
                continue
            if in_catch:
                yield finding(
                    java,
                    inner,
                    "SILENT-SKIP",
                    "continue inside a catch in a loop: the failure drops this element with no "
                    "ledger row, no refusal and no counter",
                )
                continue
            if not (names_units and records_somewhere):
                continue
            if not branch_calls or not all(is_log_call(call) for call in branch_calls):
                continue
            yield finding(
                java,
                inner,
                "SILENT-SKIP",
                f"loop over '{iterable}' skips an element after a log line and nothing else: the "
                f"log is not the ledger, and this loop accounts for its items elsewhere",
            )


def _receiver_root(java: JavaFile, name_index: int) -> str:
    """Leftmost identifier of the expression a call is made on, "" when it is a bare name.

    `run.exit()` gives `run`; `Runtime.getRuntime().halt(1)` gives `Runtime`, because the receiver
    is a call whose own receiver has to be walked back through the balanced parentheses.
    """
    back = name_index - 1
    if java.text_at(back) != ".":
        return ""
    back -= 1
    while back >= 0:
        if java.text_at(back) == ")":
            opener = java.match.get(back)
            if opener is None:
                return ""
            back = opener - 1
            continue
        token = java.tokens[back]
        if token.kind != "id":
            return ""
        if java.text_at(back - 1) == ".":
            back -= 2
            continue
        return token.text
    return ""


def _ends_the_process(java: JavaFile, call: "Call") -> bool:
    """Is this call the JVM's own process exit — `System.exit(n)` or `Runtime.halt(n)`?

    The name alone is not evidence. A record accessor named `exit` (`GitRun.exit()`) reads as a
    termination to a name-only match, and one real batch reported six of those as "exits with no
    decision line", which is a false accusation an author can only escape by renaming their accessor
    or (worse) by abstaining. So the receiver must be `System` or `Runtime` — walked through the
    call chain, since `Runtime.getRuntime().halt(n)` is the common shape — and the call must carry a
    status argument, because neither JVM method has a zero-argument form.

    Keep the receiver test, even when a regex or a name list looks simpler. The cost of widening it
    back was paid once already: the batch that hit this (UNIM-29, `l1/batch5`) renamed a record
    accessor `exit()` to `status()` to silence six findings that were not terminations at all —
    product code bending to a checker. A false positive here does not stay a false positive; it
    teaches the next author either to rename working code or to hang an `@ExplicitAbstain` on it, and
    the abstain is meant for forms that cannot be fixed in code. Do not trade that away for a shorter
    predicate.
    """
    # A zero-argument `exit()` cannot be the JVM's: both of its forms take the status code.
    if call.args[0] > call.args[1]:
        return False
    # Receiver, not name: `run.exit()` is an accessor, `System.exit(n)` is the process leaving.
    root = _receiver_root(java, call.index)
    if root == "System":
        return call.name == "exit"
    if root == "Runtime":
        return call.name in ("exit", "halt")
    return False


@rule(
    "NO-DECISION-EXIT",
    "error",
    "A run path that exits non-zero without a decision line or a code.",
    prevents=(
        "EXIT_REFUSED and a plain JVM crash share the exit code 1 in this project, so an exit "
        "without a printed code cannot be attributed: the operator reads 'exit 2' and cannot tell "
        "argument error from refusal from crash."
    ),
    correct_fix=(
        "Print one 'code: evidence' line (REFUSED/USAGE …, or a registered code constant) before "
        "System.exit, or route the failure through a refuse* sink."
    ),
)
def check_no_decision_exit(java: JavaFile) -> Iterator[Finding]:
    """NO-DECISION-EXIT.

    Flags a ``System.exit(<non-zero>)`` (or ``Runtime.halt``) whose *path* emits no decision line
    and no code before it. The call must be the JVM's own: the receiver has to be ``System`` or
    ``Runtime`` (through the call chain, so ``Runtime.getRuntime().halt(n)`` counts) and the call
    must pass a status argument. A method that merely happens to be named ``exit`` — a record
    accessor like ``run.exit()``, or a bare ``exit(n)`` helper — is not a process exit. A decision line is a printed literal carrying a code-shaped token
    (``REFUSED``, ``PASS``, ``FAIL:``, ``OK:``, ``verdict=``, or any ALL_CAPS code), a refusal-sink
    call, or a call to a same-file helper (two levels deep) that does one of those. Only tokens
    before the exit count: a diagnostic printed later never explains an earlier exit.

    Legitimate forms: ``System.exit(0)``; an exit code that arrives as a *parameter*, because the
    caller made the decision (``UnimuteEntry.leave(code)``); and any path that refuses, throws a
    refusal, or prints the code first.

    A usage line is not a decision line: it names the syntax, not the outcome. That is why the
    ``用法: ...`` + ``exit(2)`` argument paths in the dev tools are reported. Their fix is one
    line, ``err.println("REFUSED/USAGE: <what was missing>")`` before the exit, and it is the
    same defect the acceptance scripts hit in 2026-11-30: ``exit=1`` with no decision line
    reads exactly like "the artifact was refused".
    """
    decision = re.compile(r"(REFUSED|PASS|FAIL|OK:|ERROR|verdict=|refusal)|([A-Z][A-Z0-9_]{3,})")
    for method in java.walk():
        if method.kind != "method" or method.body is None:
            continue
        parameters = _parameter_names(java, method)
        for call in java.calls((method.body.start, method.body.end)):
            if not _ends_the_process(java, call):
                continue
            code_tokens = [java.tokens[i] for i in range(call.args[0], call.args[1] + 1)]
            code_text = "".join(token.text for token in code_tokens)
            if code_text.strip() == "0":
                continue
            if len(code_tokens) == 1 and code_tokens[0].kind == "id" and code_tokens[0].text in parameters:
                continue
            emitted_before = _decision_before(java, method.body.start, call.index, decision, depth=0, seen=())
            emitted_inside = _decision_before(
                java, call.args[0], call.args[1] + 1, decision, depth=0, seen=()
            )
            if emitted_before or emitted_inside:
                continue
            yield finding(
                java,
                java.tokens[call.index],
                "NO-DECISION-EXIT",
                f"{method.name} exits with '{code_text}' before printing any decision line or code: "
                f"an operator cannot attribute this exit",
            )


def _local_holds_decision(
    java: JavaFile, start: int, stop: int, name: str, pattern: re.Pattern
) -> bool:
    """Does `name` still hold a decision-shaped literal where it is used?

    `String message = "REFUSED/USAGE: ..."; ...; System.err.println(message);` prints its
    decision, so it must not be reported. Only the assignment that *reaches* the use counts, so the
    last one before it decides, and only a plain assignment counts: `==` is a comparison, not a
    write, and `mode == "ERROR"` upstream must not turn `println(mode)` into a decision line. This
    is a one-level syntactic trace — it does not follow branches, so an assignment in a branch is
    accepted on the same footing as one before the branch, which is the boundary of the rule.
    A write qualified by `this` counts: `this.message` is the field the bare name reads. A write
    through any other receiver does not, and this is deliberate. A token-level trace cannot prove
    which storage a bare name reads once nesting, shadowing and record components are in play —
    three rounds of trying each answered one shape and broke another, one of them by crediting an
    outer write to a field the inner type owns, which hides a real defect. So the rule declines:
    when the only write is `A.field = …`, the site stays counted, and the fix at the site is one
    line — print the decision literal where the exit is, or carry it in a local.

    Declared scope: one level of storage identity (`this` or a bare name), one path. That is the
    whole of it, so a reader can tell what a site would have to look like to be missed.
    """
    tokens = java.tokens
    last = None
    for index in range(start, min(stop, len(tokens) - 1)):
        if tokens[index].kind != "id" or tokens[index].text != name:
            continue
        if java.text_at(index + 1) != "=" or java.text_at(index + 2) == "=":
            continue
        if java.text_at(index - 1) == ".":
            if java.text_at(index - 2) != "this":
                continue
        last = index
    if last is None:
        return False
    probe = last + 2
    while probe < len(tokens) and tokens[probe].text != ";":
        if tokens[probe].kind == "str" and pattern.search(tokens[probe].text):
            return True
        probe += 1
    return False


def _parameter_names(java: JavaFile, method: Node) -> set:
    """Formal parameter names of this method, read from its own parameter list only.

    The declaration may start with annotations, and an annotation's parentheses look exactly like a
    parameter list to a token scan (`@Named(value = x)`), so the list is the one whose group ends
    right before the body (or before a `throws` clause).
    """
    names = set()
    header = None
    for index in range(method.start, method.body.start):
        if java.tokens[index].text != "(":
            continue
        close = java.match[index]
        if close >= method.body.start:
            continue
        rest = java.text((close + 1, method.body.start - 1)).strip()
        if rest and not rest.startswith("throws"):
            continue
        header = index
    if header is None:
        return names
    for position in range(header + 1, java.match[header]):
        token = java.tokens[position]
        if token.kind == "id" and java.text_at(position + 1) in (",", ")") and java.text_at(position - 1) != ".":
            names.add(token.text)
    return names


def _decision_before(
    java: JavaFile, start: int, stop: int, pattern: re.Pattern, depth: int, seen: Tuple[str, ...]
) -> bool:
    """Is a decision line or a code actually *printed* on this path before the exit?

    A code-shaped string literal alone does not count: `String m = "REFUSED/USAGE"; exit(2);`
    prints nothing, and that is precisely the shape this rule exists to catch. Only a literal
    that reaches an output call (print/println/printf/format/log family) counts, together with a
    refusal-sink call, a refusal throw, or a call to a same-file helper that does one of those.
    """
    span = (start, stop - 1)
    emitting = {
        "print", "println", "printf", "log", "info", "warn", "warning",
        "error", "debug", "trace", "fine", "finer", "finest", "severe",
    }
    for call in java.calls(span):
        if call.name in emitting:
            for index in range(call.args[0], call.args[1] + 1):
                token = java.tokens[index]
                if token.kind == "str" and pattern.search(token.text):
                    return True
                if token.kind == "id" and _local_holds_decision(java, start, index, token.text, pattern):
                    return True
        if is_sink_call(call) or call.receiver in REFUSAL_RECEIVERS or "Refus" in call.receiver:
            return True
    if java.has_word(span, "throw"):
        window = java.text((start, min(start + 60, stop - 1)))
        if "Refus" in window or "refuse" in window:
            return True
    if depth < 2:
        for call in java.calls(span):
            if call.name in seen:
                continue
            for target in java.methods_by_name.get(call.name, []):
                if target.body is not None and _decision_before(
                    java, target.body.start, target.body.end, pattern, depth + 1, seen + (call.name,)
                ):
                    return True
    return False


@rule(
    "NULL-GUARD-DEFAULT",
    "error",
    "A null/empty guard whose branch silently returns a default.",
    prevents=(
        "`if (x == null) return null;` is the same defect family as DEFAULT-AFTER-CATCH one line "
        "removed: absence becomes indistinguishable from an empty answer, and the three current "
        "findings in XrefCoverageMain are that shape."
    ),
    correct_fix=(
        "Carry the absence out explicitly: return a typed absence (Optional.empty(), whose caller "
        "must handle it), throw, or call a refusal/ledger sink. Do not return null/false/0/an empty "
        "collection from the guard. A recorded reason next to the empty Optional is better, but this "
        "rule does not demand it: the defect it guards against is an absence nobody can observe."
    ),
)
def check_null_guard_default(java: JavaFile) -> Iterator[Finding]:
    """NULL-GUARD-DEFAULT.

    Flags an ``if`` whose condition tests nullness (``== null`` / ``!= null``),
    ``Objects.isNull``/``Objects.nonNull``, or ``Optional.isEmpty()/isPresent()`` on a variable
    declared ``Optional`` in the same file, where the *missing* branch is a single-statement
    silent exit: ``return;``, a default return, ``continue`` or ``break``.

    Legitimate forms: the missing branch throws, refuses, records a ledger row, returns a
    non-default value derived from the evidence, returns a typed absence (``Optional.empty()`` is
    not a silent default: the caller cannot use it without deciding what absence means), or does
    anything more than one silent statement. Shims are out of scope for the same reason as
    SWALLOWED-CATCH.

    A site covered by an ``@ExplicitAbstain(clause = "...")`` annotation on **its own** declaration
    (the annotation prefix of the nearest enclosing method or class, never a sibling's) is still
    reported, but labelled ``[abstained CLS-xxx]`` and excluded from the counts: the surface stays
    visible in the advisory output, and the gate is not moved by a comment. An annotation whose
    credential does not hold — no clause, an unregistered clause, a placeholder reason — exempts
    nothing, so the site is counted and ``ABSTAIN-CREDENTIAL`` reports the annotation itself.
    """
    optional_names = _optional_variable_names(java)
    for node in java.walk():
        if node.kind != "if" or node.cond is None:
            continue
        display = java.text(node.cond)
        # Conditions are matched on the glued token text: text() inserts a space before every
        # identifier ("Objects. isNull( x)"), which would defeat every `Objects.isNull(` test.
        condition = java.flat(node.cond)
        missing_when_true = None
        if re.search(r"(==|!=)\s*null(?!\w)|Objects\.(isNull|nonNull)\(", condition):
            if re.search(r"==\s*null(?!\w)", condition) or "Objects.isNull(" in condition:
                missing_when_true = True
            elif re.search(r"!=\s*null(?!\w)", condition) or "Objects.nonNull(" in condition:
                missing_when_true = False
        elif any(
            re.search(rf"\b{re.escape(name)}\.(isEmpty|isPresent)\(", condition)
            for name in optional_names
        ):
            negated = bool(re.search(r"!\s*\w+\.(isEmpty|isPresent)\(", condition))
            if re.search(r"\.isEmpty\(", condition):
                missing_when_true = not negated
            else:
                missing_when_true = negated
        if missing_when_true is None:
            continue
        branch = node.body if missing_when_true else node.orelse
        if branch is None:
            continue
        if reports_failure(java, branch):
            continue
        shape = silent_exit_kind(java, branch)
        if shape is None:
            continue
        clause = java.abstained_for(node)
        suffix = f" [abstained {clause}]" if clause else ""
        yield finding(
            java,
            node,
            "NULL-GUARD-DEFAULT",
            f"guard '{display}' takes a silent '{shape}' instead of carrying the absence out: "
            f"the caller cannot tell 'missing' from an empty answer{suffix}",
            abstained=clause,
        )


@rule(
    "ABSTAIN-CREDENTIAL",
    "error",
    "An @ExplicitAbstain that cites no registered clause or states a placeholder reason.",
    prevents=(
        "The abstain annotation is the one exemption route in this repository, so a broken "
        "credential is where it gets abused: `clause = \"CLS-999\"` cites a clause that does not "
        "exist, and `reason = \"to be done later\"` is sixteen characters that say nothing. Both "
        "used to remove a site from the count silently."
    ),
    correct_fix=(
        "Fix the code so the annotation is unnecessary, which is the answer almost every time. When "
        "the form genuinely cannot be removed, cite a clause id that exists in "
        "contracts/clauses.json and write the reason that stops the fix, not when you intend to do it."
    ),
)
def check_abstain_credential(java: JavaFile) -> Iterator[Finding]:
    """ABSTAIN-CREDENTIAL.

    Reports every ``@ExplicitAbstain`` whose credential does not hold: no ``clause``, a clause id
    absent from ``contracts/clauses.json``, a reason shorter than twelve characters, a reason from
    the placeholder list (``later``, ``todo``, ``temporary``, ``for now`` …), or a reason that just
    repeats the clause id. The site it was meant to exempt stays counted, and this finding says why
    in the same output, so a broken abstain is never a silent failure.

    An annotation whose clause cannot be checked — the registry is unreachable from the scanned
    path, so ``clause_ids`` is ``None`` — is reported by shapes only (id present, reason present):
    the scanner says so on the summary line instead of pretending the id was verified.
    """
    for token, clause, rejection in java.abstract_annotations():
        if not rejection:
            continue
        yield finding(
            java,
            token,
            "ABSTAIN-CREDENTIAL",
            f"@ExplicitAbstain does not license an exemption here: {rejection}",
        )


def _optional_variable_names(java: JavaFile) -> set:
    """Variables whose declared type is Optional; ``.isEmpty()`` on a String or List is not this rule."""
    names = set()
    tokens = java.tokens
    for index, token in enumerate(tokens):
        if token.kind != "id":
            continue
        if token.text in ("Optional", "java.util.Optional"):
            cursor = index + 1
            if java.text_at(cursor) == "<":
                depth = 0
                while cursor < len(tokens):
                    if tokens[cursor].text == "<":
                        depth += 1
                    elif tokens[cursor].text == ">":
                        depth -= 1
                        if depth == 0:
                            cursor += 1
                            break
                    cursor += 1
            if (
                cursor < len(tokens)
                and tokens[cursor].kind == "id"
                and tokens[cursor].text not in ("of", "ofNullable", "empty", "Optional")
            ):
                names.add(tokens[cursor].text)
        elif token.text == "var":
            if java.text_at(index + 2) == "=" and java.text_at(index + 3) in ("Optional", "java"):
                names.add(java.text_at(index + 1))
    return names


@rule(
    "DEAD-PREDICATE-HINT",
    "hint",
    "A predicate that can never be false for the value it actually receives.",
    prevents=(
        "A guard that can never fire is worse than no guard: it reads as a check in review and "
        "in the audit, and the branch behind it never runs."
    ),
    correct_fix=(
        "Delete the dead predicate and let the failure it was supposed to catch be handled "
        "where it happens, or compare against the thing that can actually vary."
    ),
)
def check_dead_predicate(java: JavaFile) -> Iterator[Finding]:
    """DEAD-PREDICATE-HINT (hint, not an error).

    Only the two mechanical cases, which are decidable from a handful of tokens:

    1. ``x != null`` (or ``x == null``) where ``x`` was assigned a ``new …`` within the two
       preceding statements of the same block — the check is constant;
    2. ``map.containsKey(k)`` immediately after ``map.put(k, …)`` or ``putIfAbsent(k, …)`` in the
       same block — the key was just inserted, so the membership test is constant.

    Anything that only *may* insert is not evidence, and this rule is deliberately narrow about it:
    ``get`` never inserts, so ``value = map.get(k); if (map.containsKey(k))`` is a legitimate
    "absent versus null value" check; ``computeIfAbsent`` inserts only when the mapping function
    returns non-null, and ``merge`` removes the mapping when the remapping function returns null,
    so neither proves the key is present. All three stay quiet.

    Anything needing data flow across methods or branches is out of scope on purpose: a hint
    that guesses is noise, and noise is how a gate gets switched off.
    """
    for block in java.walk():
        if block.kind not in ("block", "method", "class"):
            continue
        statements = block.children
        for position, statement in enumerate(statements):
            if statement.kind != "if" or statement.cond is None:
                continue
            condition = java.text(statement.cond)
            recent = statements[max(0, position - 2) : position]
            recent_text = " ".join(java.flat(item) for item in recent)
            for name in set(re.findall(r"\b([A-Za-z_$][\w$]*)\s*=\s*new\b", recent_text)):
                if re.search(rf"\b{re.escape(name)}\s*(==|!=)\s*null\b", condition):
                    yield finding(
                        java,
                        statement,
                        "DEAD-PREDICATE-HINT",
                        f"'{name}' was assigned a new object two statements above, so "
                        f"'{name} {('==' if '==' in condition else '!=')} null' never varies",
                    )
            for map_name, key_name in re.findall(
                r"\b([A-Za-z_$][\w$]*)\.(?:put|putIfAbsent)\(\s*([A-Za-z_$][\w$]*)",
                recent_text,
            ):
                if re.search(
                    rf"\b{re.escape(map_name)}\s*\.\s*containsKey\s*\(\s*{re.escape(key_name)}\s*\)",
                    condition,
                ):
                    yield finding(
                        java,
                        statement,
                        "DEAD-PREDICATE-HINT",
                        f"'{key_name}' was just inserted into '{map_name}', so "
                        f"'{map_name}.containsKey({key_name})' is constant here",
                    )


# --------------------------------------------------------------------------------------
# Scope: which files a rule is allowed to judge
# --------------------------------------------------------------------------------------

SHIM_ROOTS = (
    "net/fabricmc/",
    "net/minecraftforge/",
    "net/neoforged/",
    "org/spongepowered/",
    "org/apache/",
    "cpw/mods/",
)


def is_shim(path: str) -> bool:
    normalized = path.replace("\\", "/")
    for root in SHIM_ROOTS:
        if f"src/main/java/{root}" in normalized:
            return True
    return False


SHIM_EXEMPT_RULES = {"SWALLOWED-CATCH", "DEFAULT-AFTER-CATCH", "NULL-GUARD-DEFAULT"}


# --------------------------------------------------------------------------------------
# Script pass: command lines must be ASCII
# --------------------------------------------------------------------------------------

SCRIPT_SUFFIXES = {".sh", ".ps1", ".bat"}

# Verbs whose *body* may carry prose: the body is an argument, not a word the shell resolves as a
# command name. Only a single-quoted body qualifies. `echo "..."` does not, because the payload is
# spliced into a word the shell evaluates -- that is exactly how a Chinese prose sentence once ran
# as a command name ("... is not recognized as an internal or external command").
PROSE_VERBS = {"printf", "echo", "write-host", "write-output"}

# Baseline for CMD-NON-ASCII, one line per file: `<path> <budget> <reason>`. `budget` is the number
# of pre-existing sites in that file; only findings beyond it are reported, so a file with a budget
# of 5 that grows to 7 fails with 2 findings. The reason is required -- a budget without one is an
# unexplained hole, and this file is the only exemption route for this rule.
SCRIPT_WHITELIST = Path(__file__).with_name("ascii-whitelist.txt")


@dataclass(frozen=True)
class ScriptFile:
    path: str
    text: str

    @property
    def suffix(self) -> str:
        return Path(self.path).suffix.lower()

    @property
    def lines(self) -> List[str]:
        return self.text.split("\n")


def script_comment_start(line: str, suffix: str) -> int:
    """Index where the shell/PS/batch parser stops reading this line (len(line) = nothing stripped).

    A '#' inside quotes is data, not a comment; '#' preceded by a non-space is part of a word
    (``${#arr[@]}``). Batch comments are whole lines only, so they carry no trailing form here.
    """
    stripped = line.lstrip()
    if suffix == ".bat":
        lowered = stripped.lower()
        if lowered.startswith("rem ") or lowered.startswith("::"):
            return 0
        return len(line)
    quote = ""
    index = 0
    while index < len(line):
        ch = line[index]
        if quote:
            if ch == "\\" and quote == '"':
                index += 2
                continue
            if ch == quote:
                quote = ""
        elif ch in ("'", '"'):
            quote = ch
        elif ch == "#" and (index == 0 or line[index - 1] in " \t"):
            return index
        index += 1
    return len(line)


def word_before(code: str, index: int) -> str:
    """The last bare word before `index`, lowercased (recognises printf / echo / Write-Host)."""
    end = index
    while end > 0 and code[end - 1] in " \t":
        end -= 1
    start = end
    while start > 0 and (code[start - 1].isalnum() or code[start - 1] in "-_."):
        start -= 1
    return code[start:end].lower()


SEPARATORS = ("&&", "||", "|", ";", "&")
ASSIGNMENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")


def command_words(code: str) -> Iterator[Tuple[str, int]]:
    """Yield (word, start index) for every word the shell resolves in *command position*.

    Command position is the first word of the line and the first word after `&&`, `||`, `|`, `;` or
    `&`. Three constructs are skipped because the shell does not resolve them as command names:
    `VAR=value` prefixes, `case` patterns (a word ending in `)`), and the message text of a
    `${VAR:?message}` expansion (the whole expansion is one word, spaces included).
    """
    index = 0
    length = len(code)
    at_command_start = True
    while index < length:
        ch = code[index]
        if ch in " \t":
            index += 1
            continue
        if code.startswith("&&", index) or code.startswith("||", index):
            at_command_start = True
            index += 2
            continue
        if ch in "|;&":
            at_command_start = True
            index += 1
            continue
        word_start = index
        quote = ""
        while index < length:
            current = code[index]
            if quote:
                if current == "\\" and quote == '"':
                    index += 2
                    continue
                if current == quote:
                    quote = ""
                index += 1
                continue
            if current == "$" and code.startswith("${", index):
                depth = 0
                while index < length:
                    if code.startswith("${", index):
                        depth += 1
                        index += 2
                        continue
                    if code[index] == "}":
                        depth -= 1
                        index += 1
                        if depth == 0:
                            break
                        continue
                    index += 1
                continue
            if current in ("'", '"'):
                quote = current
                index += 1
                continue
            if current in " \t":
                break
            if code.startswith("&&", index) or code.startswith("||", index):
                break
            if current in "|;&":
                break
            index += 1
        word = code[word_start:index]
        if at_command_start and not ASSIGNMENT.match(word) and not word.endswith(")"):
            yield word, word_start
            at_command_start = False



def non_ascii_in_command(code: str) -> Iterator[Tuple[int, str]]:
    """Yield (column, char) for non-ASCII inside a word the shell would run as a command."""
    for word, start in command_words(code):
        for offset, ch in enumerate(word):
            if ord(ch) >= 128:
                yield start + offset + 1, ch
                break



def logical_lines(raw_lines: List[str]) -> List[Tuple[int, str]]:
    """Join backslash continuations: (first physical line number, joined text).

    A command split across lines is one command; scanning the halves separately would read the tail
    of an argument list as a fresh command position (that is how `"我们自己的前提被破坏" 1`, the
    continuation of a `run_case` call, first showed up as a finding).
    """
    joined: List[Tuple[int, str]] = []
    buffer = ""
    first = 0
    for number, line in enumerate(raw_lines, start=1):
        if not buffer:
            first = number
        if line.endswith("\\"):
            buffer += line[:-1] + " "
            continue
        joined.append((first, buffer + line))
        buffer = ""
    if buffer:
        joined.append((first, buffer))
    return joined


def advance_quote(text: str, state: str) -> str:
    """The quote a line ends in ("", "'" or \'"\'), so a multi-line quoted program is skipped.

    Inline awk/python programs are commonly one `'...'` spanning many lines; their content is data
    for the shell even though it looks like commands.
    """
    index = 0
    while index < len(text):
        ch = text[index]
        if state == "'":
            if ch == "'":
                state = ""
        elif state == '"':
            if ch == "\\":
                index += 2
                continue
            if ch == '"':
                state = ""
        elif ch in ("'", '"'):
            state = ch
        index += 1
    return state


@rule(
    "CMD-NON-ASCII",
    "error",
    "Non-ASCII in a word the shell resolves as a command name.",
    prevents=(
        "A command word that reads as prose becomes a command the shell tries to resolve. Twice a "
        "Chinese sentence was handed to cmd.exe as a command name and failed with 'is not recognized "
        "as an internal or external command', which reads like a loader failure and costs a debugging "
        "round; spoken discipline did not stop it."
    ),
    correct_fix=(
        "Keep the command word ASCII and let the prose be data: pass it as an argument "
        "(echo \"...\", printf '...') or put it in a file and read the path with -F."
    ),
    applies_to="script",
)
def check_non_ascii_command(script: ScriptFile) -> Iterator[Finding]:
    """CMD-NON-ASCII.

    **The purpose is not "no Chinese in scripts" -- it is "Chinese must never be what the shell runs
    as a command".** A maintainer who reads it as the former will widen the whitelist until the rule
    means nothing; that is why this sentence is here and not in a commit message.

    Scope: a word in *command position* -- the first word of a line, or the first word after
    `&&` / `||` / `|` / `;` / `&` (VAR=value prefixes skipped, as the shell skips them). That is where
    the shell resolves a word into an executable, and where
    `'k（今天是「大量小文件」拖慢 → E'` landed and failed with "is not recognized as an internal or
    external command".

    Not in scope, deliberately: arguments (`echo "中文"`, `printf '中文'`, `ls 目录`), comment text,
    heredoc bodies (except a heredoc fed to a shell), backslash-continued tails, `${VAR:?message}`
    message text, `case` patterns, and multi-line quoted programs. Each skip is a construct the shell
    does not run as a command name, and each has a self-test case.
    """
    terminator: Optional[str] = None
    scan_body = True
    quote_state = ""
    for number, text in logical_lines(script.lines):
        if terminator is not None:
            if text.strip() == terminator:
                terminator = None
                continue
            if not scan_body:
                continue
        if quote_state:
            quote_state = advance_quote(text, quote_state)
            continue
        limit = script_comment_start(text, script.suffix)
        code = text[:limit]
        opens = heredoc_start(code, script.suffix)
        if opens is not None:
            terminator, scan_body = opens
        for column, ch in non_ascii_in_command(code):
            yield Finding(
                script.path,
                number,
                column,
                "CMD-NON-ASCII",
                "error",
                "non-ASCII {hex} where the shell resolves a command name: {text!r} -- keep the "
                "command word ASCII; put the prose in a quoted argument (echo \"...\", "
                "printf '...'), or in a file read with -F".format(
                    hex=hex(ord(ch)), text=text.strip()
                ),
            )
            break
        quote_state = advance_quote(code, "")



HEREDOC = re.compile("<<-?\s*['\"]?([A-Za-z_][A-Za-z0-9_.-]*)")
SHELL_HEREDOC_VERBS = {"bash", "sh", "zsh", "dash", "ksh"}


def heredoc_start(code: str, suffix: str) -> Optional[Tuple[str, bool]]:
    """(terminator, scan_body) when this line opens a heredoc, else None.

    scan_body is true only when the heredoc is fed to a shell, so the body is still shell source;
    every other body (python, json, sql) is data and is skipped.
    """
    if suffix == ".bat":
        return None
    match = HEREDOC.search(code)
    if match is None:
        return None
    verb = word_before(code, match.start())
    return match.group(1), verb in SHELL_HEREDOC_VERBS


def collect_scripts(roots: Sequence[Path]) -> List[Path]:
    files: List[Path] = []
    for root in roots:
        if root.is_file():
            if root.suffix.lower() in SCRIPT_SUFFIXES:
                files.append(root)
            continue
        if not root.is_dir():
            continue
        files.extend(
            sorted(
                path
                for path in root.rglob("*")
                if path.is_file() and path.suffix.lower() in SCRIPT_SUFFIXES
            )
        )
    return files


@dataclass(frozen=True)
class WhitelistEntry:
    budget: int
    reason: str
    expires: str


@dataclass(frozen=True)
class Whitelist:
    entries: "Dict[str, WhitelistEntry]"
    expired: "List[Tuple[str, WhitelistEntry]]"
    invalid: "List[str]"


def parse_whitelist(text, today):
    """Parse `<path> <budget> <reason...> <expires>` lines into entries, expired and invalid.

    Four columns in that order; the reason may contain spaces (path = first token, budget = second,
    expiry = last, everything between is the reason). An entry missing a reason, a parsable budget
    or a parsable ISO date is `invalid` and the caller refuses to scan: a budget nobody can read is
    not a budget. `today` is ISO; an entry expiring before it is `expired`, which the caller reports
    as `WHITELIST-EXPIRED` and fails on -- an expiry nobody acts on would be decoration.
    """
    entries = {}
    expired = []
    invalid = []
    for raw in text.split(chr(10)):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split(None, 2)
        if len(parts) < 3:
            invalid.append(line)
            continue
        path, budget_text, rest = parts
        reason, _, expires = rest.rpartition(" ")
        try:
            budget = int(budget_text)
            deadline = date.fromisoformat(expires.strip())
            today_date = date.fromisoformat(today)
        except ValueError:
            invalid.append(line)
            continue
        if not reason.strip():
            invalid.append(line)
            continue
        entry = WhitelistEntry(budget, reason.strip(), expires.strip())
        entries[path] = entry
        if deadline < today_date:
            expired.append((path, entry))
    return Whitelist(entries, expired, invalid)


def load_script_whitelist():
    if not SCRIPT_WHITELIST.is_file():
        return Whitelist({}, [], [])
    return parse_whitelist(
        SCRIPT_WHITELIST.read_text(encoding="utf-8"), date.today().isoformat()
    )



def scan_scripts(roots: Sequence[Path]) -> Tuple[List[Finding], int, Whitelist]:
    whitelist = load_script_whitelist()
    budgets = {path: entry.budget for path, entry in whitelist.entries.items()}
    findings: List[Finding] = []
    scanned = 0
    for path in collect_scripts(roots):
        name = display(path)
        scanned += 1
        raw = path.read_bytes()
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            # Not UTF-8 (a legacy batch file). latin-1 maps every byte to a character, so the
            # non-ASCII bytes stay visible instead of aborting the pass; nothing is dropped.
            text = raw.decode("latin-1")
        script = ScriptFile(name, text)
        local: List[Finding] = []
        for registered in RULES:
            if registered.applies_to != "script":
                continue
            local.extend(registered.check(script))
        # The budget consumes the pre-existing sites (lowest line first), so a file may not grow past
        # its baseline. Going under is silent: a cleanup needs no ceremony, growth needs a reason.
        local.sort(key=lambda item: (item.line, item.column, item.rule_id))
        findings.extend(local[budgets.get(name, 0):])
    findings.sort(key=lambda item: (item.path, item.line, item.column, item.rule_id))
    return findings, scanned, whitelist


# --------------------------------------------------------------------------------------
# Driver
# --------------------------------------------------------------------------------------


def load_clause_registry(roots: Sequence[Path]) -> Optional[Set[str]]:
    """Clause ids registered in ``contracts/clauses.json``, or None when it is not reachable.

    The registry is looked up from the working directory and from every parent of every scanned
    root, so the scan works from the repository root and from a worktree below it. Returning None is
    a fact the summary states out loud: an abstain clause id cannot be verified without the file,
    and "we could not check" must never read as "it checked out".
    """
    candidates: List[Path] = [Path.cwd() / "contracts" / "clauses.json"]
    for root in roots:
        for parent in root.parents:
            candidates.append(parent / "contracts" / "clauses.json")
    for candidate in candidates:
        if not candidate.is_file():
            continue
        try:
            payload = json.loads(candidate.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
        clauses = payload.get("clauses")
        if not isinstance(clauses, list):
            continue
        return {
            item["id"]
            for item in clauses
            if isinstance(item, dict) and isinstance(item.get("id"), str)
        }
    return None


def collect_files(roots: Sequence[Path]) -> List[Path]:
    files: List[Path] = []
    for root in roots:
        if root.is_file():
            if root.suffix == ".java":
                files.append(root)
            continue
        if not root.is_dir():
            raise ScanError(f"no such path: {root}")
        files.extend(sorted(path for path in root.rglob("*.java") if path.is_file()))
    return files


def display(path: Path) -> str:
    try:
        return path.resolve().relative_to(Path.cwd().resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def scan(files: Sequence[Path], clause_ids: Optional[Set[str]] = None) -> Tuple[List[Finding], dict]:
    findings: List[Finding] = []
    totals: dict = {kind: 0 for kind in JavaFile.STRUCTURES}
    for path in files:
        name = display(path)
        try:
            source = path.read_text(encoding="utf-8")
        except UnicodeDecodeError as error:
            raise ScanError(f"{name}: not UTF-8 ({error})") from error
        java = JavaFile(name, source, clause_ids)
        for kind, (_keywords, nodes) in java.structure.items():
            totals[kind] += nodes
        for registered in RULES:
            if registered.applies_to != "java":
                continue
            if registered.rule_id in SHIM_EXEMPT_RULES and is_shim(name):
                continue
            findings.extend(registered.check(java))
    findings.sort(key=lambda item: (item.path, item.line, item.column, item.rule_id))
    return findings, totals


def expired_lines(expired: Sequence[Tuple[str, "WhitelistEntry"]]) -> List[str]:
    return [
        f"WHITELIST-EXPIRED: {path} expired on {entry.expires} (budget {entry.budget})"
        for path, entry in expired
    ]


def summarize(
    files: int,
    findings: Sequence[Finding],
    totals: dict,
    strict_hints: bool,
    advisory: bool = False,
    clauses_verified: bool = True,
    scripts: int = 0,
    whitelisted: int = 0,
    expired: Sequence[Tuple[str, "WhitelistEntry"]] = (),
) -> Tuple[str, int]:
    counted = [item for item in findings if not item.abstained]
    abstained = [item for item in findings if item.abstained]
    counts = {registered.rule_id: 0 for registered in RULES}
    for item in counted:
        counts[item.rule_id] += 1
    errors = sum(1 for item in counted if item.severity == "error")
    hints = len(counted) - errors
    structures = " ".join(f"{kind}={totals.get(kind, 0)}" for kind in JavaFile.STRUCTURES)
    # Says out loud when an abstain clause id could not be checked against the registry, so "not
    # verified" never reads as "verified".
    registry_note = (
        []
        if clauses_verified
        else ["abstain clause ids unverified: contracts/clauses.json not found from this path"]
    )
    lines: List[str] = []
    if not counted:
        lines.append(
            f"OK: 0 findings -- {len(RULES)} rules over {files} files "
            f"({', '.join(registered.rule_id for registered in RULES)})"
        )
        lines.append(f"structures scanned: {structures}")
        lines.append(f"scripts scanned: {scripts} (whitelisted: {whitelisted})")
        lines.extend(expired_lines(expired))
        lines.extend(registry_note)
        if abstained:
            lines.append(abstain_note(abstained, len(counted)))
        return "\n".join(lines), 0
    headline = "ADVISORY" if advisory else "FAIL"
    lines.append(
        f"{headline}: {len(counted)} findings ({errors} errors, {hints} hints) "
        f"-- {len(RULES)} rules over {files} files"
    )
    lines.append(f"structures scanned: {structures}")
    lines.append(f"scripts scanned: {scripts} (whitelisted: {whitelisted})")
    lines.extend(expired_lines(expired))
    lines.extend(registry_note)
    width = max(len(registered.rule_id) for registered in RULES)
    for registered in RULES:
        tag = " (hint, non-blocking)" if registered.severity == "hint" else ""
        lines.append(f"  {registered.rule_id.ljust(width)}  {counts[registered.rule_id]}{tag}")
    if abstained:
        lines.append(abstain_note(abstained, len(counted)))
    if advisory:
        # Staged introduction: keep the count visible on every run, but do not paint the pipeline
        # red for a second reason while the first gate is still clearing. Flip by dropping the flag
        # from the CI step once this reaches zero.
        lines.append(f"lint findings: {len(counted)} (advisory until zero)")
        return "\n".join(lines), 0
    exit_code = 1 if errors else (1 if (hints and strict_hints) else 0)
    if hints and not errors:
        lines.append("hints do not fail the gate; pass --strict-hints to make them do so")
    return "\n".join(lines), exit_code


def abstain_note(abstained: Sequence[Finding], counted: int) -> str:
    """Abstained findings print with their clause and are stated as their own number.

    Both numbers always appear in the summary: a growing abstain list has to be visible as a count,
    never as an absence, or the gate slowly becomes decoration.
    """
    clauses = sorted({item.abstained for item in abstained})
    return (
        f"abstained: {len(abstained)} printed but not counted (counted: {counted}; "
        f"@ExplicitAbstain cites {', '.join(clauses)})"
    )


# --------------------------------------------------------------------------------------
# Self-test: proves every rule fires and every documented legitimate form stays quiet
# --------------------------------------------------------------------------------------

SELF_TEST_CASES: List[Tuple[str, str, str, object]] = [
    (
        "SWALLOWED-CATCH",
        "positive",
        """
class A {
    void run() {
        try {
            work();
        } catch (java.io.IOException e) {
            System.out.println("read failed");
        }
    }
}
""",
        True,
    ),
    (
        "SWALLOWED-CATCH",
        "legit: refusal sink",
        """
class A {
    void run() {
        try {
            work();
        } catch (java.io.IOException e) {
            refuseUnreadable(e);
        }
    }
    void refuseUnreadable(Exception e) { throw new IllegalStateException(e); }
}
""",
        False,
    ),
    (
        "SWALLOWED-CATCH",
        "legit: interrupt restored",
        """
class A {
    void run() {
        try {
            Thread.sleep(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
""",
        False,
    ),
    (
        "INTERRUPT-DROPPED",
        "positive",
        """
class A {
    void run() {
        try {
            Thread.sleep(1);
        } catch (InterruptedException e) {
            return;
        }
    }
}
""",
        True,
    ),
    (
        "DEFAULT-AFTER-CATCH",
        "positive",
        """
class A {
    String name() {
        try {
            return look();
        } catch (RuntimeException e) {
            return null;
        }
    }
    String look() { return "x"; }
}
""",
        True,
    ),
    (
        "SWALLOWED-CATCH",
        "legit: do-while parses (coverage check must accept the trailing while)",
        """
class A {
    void run(java.util.List<String> names) {
        java.util.Iterator<String> iterator = names.iterator();
        do {
            try {
                work(iterator.next());
            } catch (java.lang.IllegalStateException e) {
                throw new IllegalStateException(e);
            }
        } while (iterator.hasNext());
    }
    void work(String name) {}
}
""",
        False,
    ),
    (
        "SILENT-SKIP",
        "positive: log-only skip",
        """
class A {
    void run(java.util.List<String> artifacts, java.util.List<String> seen) {
        for (String artifact : artifacts) {
            if (artifact.isEmpty()) {
                System.out.println("skipping empty artifact");
                continue;
            }
            seen.add(artifact);
        }
    }
}
""",
        True,
    ),
    (
        "SILENT-SKIP",
        "positive: continue inside a catch",
        """
class A {
    void run(java.util.List<String> names, java.util.List<String> seen) {
        for (String name : names) {
            try {
                seen.add(load(name));
            } catch (java.io.IOException e) {
                continue;
            }
        }
    }
    String load(String s) { return s; }
}
""",
        True,
    ),
    (
        "SILENT-SKIP",
        "legit: plain filter",
        """
class A {
    void run(java.util.List<String> artifacts, java.util.List<String> seen) {
        for (String artifact : artifacts) {
            if (!artifact.endsWith(".jar")) {
                continue;
            }
            seen.add(artifact);
        }
    }
}
""",
        False,
    ),
    (
        "SILENT-SKIP",
        "legit: skip is recorded",
        """
class A {
    void run(java.util.List<String> artifacts, java.util.List<String> seen) {
        for (String artifact : artifacts) {
            if (!artifact.endsWith(".jar")) {
                System.out.println("not a jar");
                ledger.record("SKIPPED", artifact);
                continue;
            }
            seen.add(artifact);
        }
    }
}
""",
        False,
    ),
    (
        "NO-DECISION-EXIT",
        "positive",
        """
class A {
    public static void main(String[] args) {
        if (args.length == 0) {
            System.err.println("用法: A <x>");
            System.exit(2);
        }
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "legit: decision printed through a variable",
        """
class A {
    public static void main(String[] args) {
        String message = "REFUSED/USAGE: missing argument";
        System.err.println(message);
        System.exit(2);
    }
}
""",
        False,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: decision text built but never printed",
        """
class A {
    public static void main(String[] args) {
        String message = "REFUSED/USAGE";
        System.exit(2);
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "legit: decision line before exit",
        """
class A {
    public static void main(String[] args) {
        System.err.println("REFUSED/USAGE: missing argument");
        System.exit(2);
    }
}
""",
        False,
    ),
    (
        "NO-DECISION-EXIT",
        "legit: decision field assigned through this",
        """
class A {
    private String message;
    public static void main(String[] args) {
        this.message = "REFUSED/USAGE: missing argument";
        System.err.println(message);
        System.exit(2);
    }
}
""",
        False,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: a write through another object is not evidence",
        """
class A {
    private String message;
    void run() {
        other.message = "REFUSED/USAGE: missing argument";
        System.err.println(message);
        System.exit(2);
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: a class-qualified write is not evidence (deliberate narrowing)",
        """
class A {
    static String message;
    static class B {
        static String message;
        void run() {
            A.message = "REFUSED/USAGE: missing argument";
            System.err.println(message);
            System.exit(2);
        }
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: a write through a sibling type is not evidence",
        """
class A {
    static String message;
}
class B {
    private String message;
    void run() {
        A.message = "REFUSED/USAGE: missing argument";
        System.err.println(message);
        System.exit(2);
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "legit: a record accessor named exit is not a process exit",
        """
class A {
    record GitRun(int exit, String output) { }
    String gitOutput() {
        GitRun run = new GitRun(0, "");
        if (run.exit() != 0) {
            return run.output() + " REFUSED: git failed";
        }
        return run.output();
    }
}
""",
        False,
    ),
    (
        "NO-DECISION-EXIT",
        "legit: a bare exit(...) helper is not the JVM exit",
        """
class A {
    void run() {
        exit(2);
    }
    void exit(int code) {
        throw new IllegalStateException("local helper " + code);
    }
}
""",
        False,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: Runtime.getRuntime().halt without a decision line",
        """
class A {
    public static void main(String[] args) {
        Runtime.getRuntime().halt(3);
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: a comparison literal is not a printed decision",
        """
class A {
    public static void main(String[] args) {
        String mode = "start";
        if (mode == "ERROR") {
            System.err.println(mode);
        }
        System.exit(3);
    }
}
""",
        True,
    ),
    (
        "NO-DECISION-EXIT",
        "positive: a later overwrite discards the decision text",
        """
class A {
    public static void main(String[] args) {
        String message = "REFUSED/USAGE: missing argument";
        if (args.length == 0) {
            message = "bad input";
        }
        System.err.println(message);
        System.exit(2);
    }
}
""",
        True,
    ),
    (
        "NULL-GUARD-DEFAULT",
        "positive",
        """
class A {
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        True,
    ),
    (
        "NULL-GUARD-DEFAULT",
        "positive: Objects.isNull",
        """
class A {
    String key(String owner) {
        if (java.util.Objects.isNull(owner)) {
            return null;
        }
        return owner.trim();
    }
}
""",
        True,
    ),
    (
        "NULL-GUARD-DEFAULT",
        "positive: Optional guard",
        """
class A {
    String key(java.util.Optional<String> found) {
        if (found.isEmpty()) {
            return null;
        }
        return found.get();
    }
}
""",
        True,
    ),
    (
        "DEFAULT-AFTER-CATCH",
        "positive: empty collection factory",
        """
class A {
    java.util.List<String> names() {
        try {
            return look();
        } catch (RuntimeException e) {
            return java.util.List.of();
        }
    }
    java.util.List<String> look() { return java.util.List.of("x"); }
}
""",
        True,
    ),
    (
        "NULL-GUARD-DEFAULT",
        "abstained: annotated guard is printed but not counted",
        """
class A {
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-003", reason = "both ends absent is the IR absence")
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        "abstained",
    ),
    (
        "NULL-GUARD-DEFAULT",
        "positive: abstain with a placeholder reason stays counted",
        """
class A {
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-003", reason = "later")
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        True,
    ),
    (
        "NULL-GUARD-DEFAULT",
        "legit: guard refuses",
        """
class A {
    String key(String owner) {
        if (owner == null) {
            return refuseMissingOwner();
        }
        return owner.trim();
    }
    String refuseMissingOwner() { throw new IllegalStateException("owner"); }
}
""",
        False,
    ),
    (
        "NULL-GUARD-DEFAULT",
        "counted: an annotation above does not exempt the method below",
        """
class A {
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-003", reason = "both ends absent is the IR absence")
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
    String other(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        "counted",
    ),
    (
        "ABSTAIN-CREDENTIAL",
        "positive: clause id is not in the registry",
        """
class A {
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-999", reason = "the visitor returns null when nobody wants the field")
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        True,
    ),
    (
        "ABSTAIN-CREDENTIAL",
        "positive: placeholder reason states no reason",
        """
class A {
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-003", reason = "to be done later")
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        True,
    ),
    (
        "ABSTAIN-CREDENTIAL",
        "legit: registered clause with a real reason",
        """
class A {
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-003", reason = "both ends absent is the IR absence")
    String key(String owner) {
        if (owner == null) {
            return null;
        }
        return owner.trim();
    }
}
""",
        False,
    ),
    (
        "DEAD-PREDICATE-HINT",
        "legit: merge can remove the key it just wrote",
        """
class A {
    void run(java.util.Map<String, String> map, String key) {
        map.merge(key, "value", (left, right) -> null);
        if (map.containsKey(key)) {
            System.out.println("present");
        }
    }
}
""",
        False,
    ),
    (
        "DEAD-PREDICATE-HINT",
        "positive: containsKey after put",
        """
class A {
    void run(java.util.Map<String, String> map, String key) {
        map.put(key, "value");
        if (map.containsKey(key)) {
            System.out.println("present");
        }
    }
}
""",
        True,
    ),
    (
        "DEAD-PREDICATE-HINT",
        "legit: containsKey after computeIfAbsent may be absent",
        """
class A {
    void run(java.util.Map<String, String> map, String key) {
        map.computeIfAbsent(key, name -> null);
        if (map.containsKey(key)) {
            System.out.println("present");
        }
    }
}
""",
        False,
    ),
    (
        "DEAD-PREDICATE-HINT",
        "legit: containsKey after get is an absent-vs-null check",
        """
class A {
    void run(java.util.Map<String, String> map, String key) {
        String value = map.get(key);
        if (map.containsKey(key)) {
            System.out.println(value);
        }
    }
}
""",
        False,
    ),
]



# Script-pass cases: (rule id, label, file text, expect a finding). Same contract as
# SELF_TEST_CASES -- one case proves the rule fires on the shape that caused the incident,
# the other proves a legitimate form stays quiet. A rule with only the firing case would
# be a rule that never proved it can be quiet.

# Script-pass cases: (rule id, file name, file text, expect a finding). Same contract as
# SELF_TEST_CASES -- one case proves the rule fires on the shape that caused the incident,
# and several prove the legitimate forms stay quiet. A rule with only the firing case would
# be a rule that never proved it can be quiet.
SCRIPT_SELF_TEST_CASES: List[Tuple[str, str, str, bool]] = [
    (
        "CMD-NON-ASCII",
        'prose-in-trailing-comment.sh',
        'rm -rf "$TMP" # 删除临时目录\n',
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-in-printf-payload.sh',
        "printf '删除完成\\n'\n",
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-in-batch-comment.bat',
        'rem 删除完成\n',
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-in-write-host-payload.ps1',
        "Write-Host '中文完成'\n",
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-is-an-argument.sh',
        'ls 目录\n',
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-in-echo-body.sh',
        'echo "完成"\n',
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-is-the-command.sh',
        "'k（今天是「大量小文件」拖慢 → E'\n",
        True,
    ),
    (
        "CMD-NON-ASCII",
        'prose-after-and-and.sh',
        'rm -rf "$X" && 清理目录\n',
        True,
    ),
    (
        "CMD-NON-ASCII",
        'prose-after-assignment.sh',
        'FOO=1 清理目录\n',
        True,
    ),
    (
        "CMD-NON-ASCII",
        'prose-inside-parameter-expansion.sh',
        'TREE=${TREE:?用法: TREE=<worktree 目录>} && echo "$TREE"\n',
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-in-case-pattern.sh',
        '*"中文"*) pass "evidence" ;;\n',
        False,
    ),
    (
        "CMD-NON-ASCII",
        'prose-on-a-continuation-line.sh',
        'run_case a b \\n    "中文" 1\n',
        False,
    ),
]
def self_test() -> int:
    failures: List[str] = []
    # The real registry, so a fixture cannot pass by citing a clause that does not exist.
    clause_ids = {"CLS-003", "CLS-004"}
    for rule_id, label, source, expect in SELF_TEST_CASES:
        java = JavaFile(f"<self-test:{rule_id}:{label}>", source, clause_ids)
        hits = list(next(rule for rule in RULES if rule.rule_id == rule_id).check(java))
        if expect == "abstained":
            if not hits or any(not hit.abstained for hit in hits):
                failures.append(
                    f"{rule_id} [{label}]: expected a finding labelled abstained, got {hits}"
                )
            continue
        if expect == "counted":
            if not any(not hit.abstained for hit in hits):
                failures.append(
                    f"{rule_id} [{label}]: expected at least one counted finding, got {hits}"
                )
            continue
        fired = bool(hits)
        if fired != expect:
            failures.append(
                f"{rule_id} [{label}]: expected {'a finding' if expect else 'no finding'}, "
                f"got {len(hits)}"
            )
    for rule_id, label, text, expect in SCRIPT_SELF_TEST_CASES:
        script = ScriptFile(f"<self-test:{rule_id}>/{label}", text)
        hits = list(next(rule for rule in RULES if rule.rule_id == rule_id).check(script))
        if bool(hits) != expect:
            failures.append(
                f"{rule_id} [{label}]: expected {'a finding' if expect else 'no finding'}, "
                f"got {len(hits)}"
            )
    covered = {rule_id for rule_id, _, _, _ in SELF_TEST_CASES}
    covered |= {rule_id for rule_id, _, _, _ in SCRIPT_SELF_TEST_CASES}
    for registered in RULES:
        if registered.rule_id not in covered:
            failures.append(f"{registered.rule_id}: no self-test case — a rule nobody tests can be dead")
    if failures:
        for failure in failures:
            print(f"SELFTEST FAIL: {failure}")
        return 1
    print(
        f"SELFTEST OK: {len(SELF_TEST_CASES) + len(SCRIPT_SELF_TEST_CASES)} cases "
        f"over {len(RULES)} rules"
    )
    return 0


# --------------------------------------------------------------------------------------
# CLI
# --------------------------------------------------------------------------------------


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Uniform scanner for silently-swallowed Java defects in unimute.",
        epilog="Exit codes: 0 clean, 1 findings, 2 the scan itself failed.",
    )
    parser.add_argument("paths", nargs="*", help="directories or .java files (default: src/main/java)")
    parser.add_argument("--json", action="store_true", help="machine-readable output")
    parser.add_argument("--self-test", action="store_true", help="prove every rule fires")
    parser.add_argument("--tests", action="store_true", help="also scan src/test/java by default")
    parser.add_argument("--strict-hints", action="store_true", help="let hint findings fail the gate")
    parser.add_argument(
        "--advisory",
        action="store_true",
        help="print findings and 'lint findings: N (advisory until zero)' but always exit 0",
    )
    parser.add_argument(
        "--no-scripts",
        action="store_true",
        help="skip the script pass (scripts/**, tools/**/*.sh|.ps1|.bat)",
    )
    parser.add_argument(
        "--script-root",
        action="append",
        default=[],
        metavar="PATH",
        help="root for the script pass (default: scripts tools); repeatable",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    roots = [Path(item) for item in args.paths] or [Path("src/main/java")]
    if not args.paths and args.tests:
        roots.append(Path("src/test/java"))

    try:
        files = collect_files(roots)
        if not files:
            raise ScanError(f"refusing to pass on an empty input: no .java files under {roots}")
        clause_ids = load_clause_registry(roots)
        findings, totals = scan(files, clause_ids)
        script_roots = (
            []
            if args.no_scripts
            else [Path(item) for item in args.script_root] or [Path("scripts"), Path("tools")]
        )
        script_findings, script_files, whitelist = scan_scripts(script_roots)
        for bad in whitelist.invalid:
            raise ScanError(
                "unreadable whitelist entry, want '<path> <budget> <reason> <expires-YYYY-MM-DD>': " + bad
            )
        findings.extend(script_findings)
        findings.sort(key=lambda item: (item.path, item.line, item.column, item.rule_id))
    except ScanError as error:
        print(f"SCAN ERROR: {error}", file=sys.stderr)
        return 2

    if args.json:
        counted = [item for item in findings if not item.abstained]
        counts = {registered.rule_id: 0 for registered in RULES}
        for item in counted:
            counts[item.rule_id] += 1
        payload = {
            "files": len(files),
            "scripts": script_files,
            "scriptsWhitelisted": len(whitelist.entries),
            "advisory": args.advisory,
            "counted": len(counted),
            "abstained": len(findings) - len(counted),
            "clauseRegistry": "verified" if clause_ids is not None else "not found",
            "structures": totals,
            "rules": [
                {
                    "id": registered.rule_id,
                    "severity": registered.severity,
                    "title": registered.title,
                    "prevents": registered.prevents,
                    "fix": registered.correct_fix,
                    "findings": counts[registered.rule_id],
                }
                for registered in RULES
            ],
            "findings": [
                {
                    "path": item.path,
                    "line": item.line,
                    "column": item.column,
                    "rule": item.rule_id,
                    "severity": item.severity,
                    "message": item.message,
                    "abstained": item.abstained,
                }
                for item in findings
            ],
        }
        print(json.dumps(payload, indent=2))
        if args.advisory:
            return 0
        errors = sum(1 for item in counted if item.severity == "error")
        return 1 if errors or (counted and args.strict_hints) else 0

    for item in findings:
        print(f"{item.path}:{item.line} {item.rule_id} {item.message}")
    summary, exit_code = summarize(
        len(files),
        findings,
        totals,
        args.strict_hints,
        args.advisory,
        clause_ids is not None,
        script_files,
        len(whitelist.entries),
        whitelist.expired,
    )
    print(summary)
    if whitelist.expired:
        print(f"WHITELIST-EXPIRED: {len(whitelist.expired)} budget(s) past their expiry date")
        return 1
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
