import argparse
import json
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser(description="Check the JJSON code generator's verification report.")
parser.add_argument("case", choices=("complete", "xml", "json"))
case = parser.parse_args().case

command = [
    "mvn", "-B", "-ntp", "-Psbom-report-check", "-Dgpg.skip=true",
    "-Dmaven.javadoc.skip=true", "-pl", ":jjson-codegen-maven-plugin", "-am",
    "clean", "verify",
]
if case != "complete":
    command.extend([f"-DoutputFormat={case}", "-DincludeCompileScope=false"])
exit_code = subprocess.run(command, check=False).returncode

report_path = Path("jjson-codegen-maven-plugin/target/sbom-verifier-report.json")
report = json.loads(report_path.read_text(encoding="utf-8"))
assert report["schemaVersion"] == 1
assert report["module"]["artifactId"] == "jjson-codegen-maven-plugin"
attachments = report["attachments"]

if case == "complete":
    assert exit_code == 0
    assert report["result"] == "passed"
    assert {attachment["format"] for attachment in attachments} == {"xml", "json"}
    for attachment in attachments:
        assert attachment["result"] == "passed"
        assert attachment["rules"] == [{"name": "completeness", "result": "passed", "findings": []}]
else:
    assert exit_code != 0
    assert report["result"] == "failed"
    assert len(attachments) == 1
    attachment = attachments[0]
    assert attachment["format"] == case and attachment["result"] == "failed"
    [rule] = attachment["rules"]
    assert rule["name"] == "completeness" and rule["result"] == "failed"
    assert {
        "code": "missing_dependency",
        "severity": "error",
        "details": {
            "artifact": "com.fasterxml.jackson.core:jackson-core:jar::2.22.4",
            "scope": "compile",
        },
    } in rule["findings"]

print(f"Checked {case} report. Maven exit code: {exit_code}.")
