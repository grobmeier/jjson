"""Check the archives and CycloneDX documents from a clean reactor build."""

import json
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
NOTICES = ("META-INF/LICENSE.txt", "META-INF/NOTICE.txt")


def check_sboms(target, coordinates):
    document = json.loads((target / "bom.json").read_bytes())
    component = document["metadata"]["component"]
    xml = ElementTree.parse(target / "bom.xml").find("{*}metadata/{*}component")
    keys = ("group", "name", "version")
    if tuple(component[k] for k in keys) != coordinates:
        raise SystemExit(f"{target}/bom.json has unexpected coordinates")
    if xml is None or tuple(xml.findtext("{*}" + k) for k in keys) != coordinates:
        raise SystemExit(f"{target}/bom.xml has unexpected coordinates")


def check_jar(path, suffix, major):
    with ZipFile(path) as jar:
        entries = jar.namelist()
        for name in NOTICES:
            expected = (ROOT / "distribution" / name).read_bytes()
            if entries.count(name) != 1 or jar.read(name) != expected:
                raise SystemExit(f"{path} must contain one unchanged copy of {name}")
        if suffix == "-sources":
            if not any(name.endswith(".java") for name in entries):
                raise SystemExit(f"No Java sources in {path}")
        elif suffix == "-javadoc":
            if "index.html" not in entries:
                raise SystemExit(f"No Javadoc index in {path}")
        else:
            classes = [name for name in entries if name.endswith(".class")]
            if not classes:
                raise SystemExit(f"No classes in {path}")
            for name in classes:
                if int.from_bytes(jar.read(name)[6:8], "big") != major:
                    raise SystemExit(f"{path} contains {name} with an unexpected class version")


def main():
    parent = ElementTree.parse(ROOT / "pom.xml")
    group = parent.findtext("{*}groupId")
    version = parent.findtext("{*}version")
    modules = parent.findall("{*}modules/{*}module")
    optional = parent.findall("{*}profiles/{*}profile/{*}modules/{*}module")
    for module in modules + optional:
        directory = ROOT / module.text
        pom = ElementTree.parse(directory / "pom.xml")
        artifact = pom.findtext("{*}artifactId")
        if pom.findtext("{*}parent/{*}version") != version or pom.find("{*}version") is not None:
            raise SystemExit(f"{artifact} must inherit version {version} from the root POM")
        if artifact == "jjson-bom":
            managed = pom.findall("{*}dependencyManagement/{*}dependencies/{*}dependency")
            entries = [(d.findtext("{*}groupId"), d.findtext("{*}artifactId"),
                        d.findtext("{*}version")) for d in managed]
            expected = [(group, name, "${project.version}") for name in ("jjson", "jjson-stream")]
            if sorted(entries) != expected or pom.findtext("{*}packaging") != "pom":
                raise SystemExit("The JJSON BOM must manage only the two runtime libraries")
            print(f"Verified {artifact} {version} dependency management")
            continue
        if module in optional:
            continue
        target = directory / "target"
        check_sboms(target, (group, artifact, version))
        for suffix in ("", "-sources", "-javadoc"):
            path = target / f"{artifact}-{version}{suffix}.jar"
            check_jar(path, suffix, 52 if artifact == "jjson" else 61)
        print(f"Verified {artifact} {version} archives and SBOMs")


if __name__ == "__main__":
    main()
