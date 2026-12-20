#!/usr/bin/env python3
"""Lists the classpathFromResources artifacts that recipe classes ask for and a type table doesn't provide.

A name matches the way JavaParser.dependenciesFromResources matches it: as a regular expression prefix of an
artifact's `<artifactId>-<version>`.

Usage: check_parser_classpath.py [--type-table <classpath.tsv.gz>] <jar or class directory>...

Without --type-table, the type table is the META-INF/rewrite/classpath.tsv.gz of the first jar.
"""
import argparse
import gzip
import io
import os
import re
import subprocess
import sys
import tempfile
import zipfile
from collections import defaultdict

MARKER = b"classpathFromResources"
LDC_STRING = re.compile(r"\bldc(?:_w)?\s+#\d+\s+// String (.*)$")
ARRAY_FILLING = re.compile(r"^\s*\d+: (?:dup|iconst_\w+|bipush|sipush|aastore|ldc|ldc_w)\b")
INSTRUCTION = re.compile(r"^\s*\d+: ")
CLASS_HEADER = re.compile(r"^(?:[a-z]+ )*(?:class|interface|enum|record) (\S+?)(?:<.*?>)?(?: |$)")


def type_table_artifacts(table_bytes):
    with gzip.open(io.BytesIO(table_bytes), "rt", encoding="utf-8") as table:
        next(table)
        return sorted({"-".join(line.split("\t")[1:3]) for line in table if line.strip()})


def type_table_bytes(args):
    if args.type_table:
        with open(args.type_table, "rb") as f:
            return f.read()
    with zipfile.ZipFile(args.sources[0]) as jar:
        return jar.read("META-INF/rewrite/classpath.tsv.gz")


def class_files(source):
    if os.path.isdir(source):
        for root, _, files in os.walk(source):
            for name in files:
                if name.endswith(".class"):
                    path = os.path.join(root, name)
                    with open(path, "rb") as f:
                        yield os.path.relpath(path, source), f.read()
    else:
        with zipfile.ZipFile(source) as jar:
            for name in jar.namelist():
                if name.endswith(".class") and not name.startswith("META-INF/versions/"):
                    yield name, jar.read(name)


def requested_artifacts(source):
    """Maps each artifact name passed to classpathFromResources as a constant to the classes passing it."""
    requested = defaultdict(set)
    dynamic = set()
    with tempfile.TemporaryDirectory() as scratch:
        paths = []
        for name, data in class_files(source):
            if MARKER in data:
                path = os.path.join(scratch, name)
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "wb") as f:
                    f.write(data)
                paths.append(path)
        for i in range(0, len(paths), 200):
            output = subprocess.run(["javap", "-c", "-p", *paths[i:i + 200]],
                                    capture_output=True, text=True, check=True).stdout
            current_class, names = None, None
            for line in output.splitlines():
                if header := CLASS_HEADER.match(line):
                    current_class = header.group(1)
                elif "anewarray" in line and "java/lang/String" in line:
                    names = []
                elif MARKER.decode() in line and "invoke" in line:
                    if names:
                        for artifact in names:
                            requested[artifact].add(current_class)
                    else:
                        dynamic.add(current_class)
                    names = None
                elif names is not None and ARRAY_FILLING.match(line):
                    if match := LDC_STRING.search(line):
                        names.append(match.group(1))
                elif INSTRUCTION.match(line):
                    names = None
    return requested, dynamic


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--type-table")
    parser.add_argument("sources", nargs="+")
    args = parser.parse_args()
    available = type_table_artifacts(type_table_bytes(args))
    missing = defaultdict(set)
    satisfied = set()
    for source in args.sources:
        requested, dynamic = requested_artifacts(source)
        for artifact, classes in requested.items():
            if any(re.fullmatch(artifact + ".*", a) for a in available):
                satisfied.add(artifact)
            else:
                missing[artifact].update(classes)
        for c in sorted(dynamic):
            print(f"not a constant, check by hand: {c}")
    print(f"type table: {len(available)} artifacts; requested and present: {', '.join(sorted(satisfied)) or 'none'}")
    for artifact in sorted(missing):
        classes = sorted(missing[artifact])
        print(f"MISSING {artifact} ({len(classes)} classes), e.g. {classes[0]}")
    sys.exit(1 if missing else 0)


if __name__ == "__main__":
    main()
