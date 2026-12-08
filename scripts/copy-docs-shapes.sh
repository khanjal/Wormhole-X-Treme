#!/usr/bin/env bash
# Copies the shipped gate shapes into docs/assets/shapes/ with a manifest of their names, so the
# gate viewer reads the real files. Run it before `mkdocs build` or `mkdocs serve`; the copy is
# git-ignored and the workflow does the same.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# The version 2 shapes, frozen as test resources: the viewer and the designer read the DHD pillar inside
# the shape, which the version 3 rings that ship now do not have (the DHD is a type of its own).
# Teaching them rings and DHD types is piece 9 of the 2.0 plan (#46); until then they show the shapes as 1.14 shipped them.
src="$root/src/test/resources/shapes/legacy"
dest="$root/docs/assets/shapes"

rm -rf "$dest"
mkdir -p "$dest"

names=()
for file in "$src"/*.shape; do
  cp "$file" "$dest/"
  base="$(basename "$file" .shape)"
  names+=("$base")
done

{
  printf '{\n  "shapes": [\n'
  last=$(( ${#names[@]} - 1 ))
  for i in "${!names[@]}"; do
    sep=","
    [ "$i" -eq "$last" ] && sep=""
    printf '    { "name": "%s", "file": "%s.shape" }%s\n' "${names[$i]}" "${names[$i]}" "$sep"
  done
  printf '  ]\n}\n'
} > "$dest/manifest.json"

echo "Copied ${#names[@]} shapes to docs/assets/shapes/"
