"""JaCoCo XML 보고서를 읽어 커버리지 요약을 Markdown 으로 찍는다(CI 실행 화면 Summary 용).

전체 줄·분기 비율과, 줄 커버리지가 낮은 패키지(줄 30개 이상) 10개를 보여 준다.
사용: python3 jacoco_summary.py build/reports/jacoco/test/jacocoTestReport.xml
--classes 를 붙이면 클래스마다 줄 커버리지를 낮은 순으로 모두 찍는다(로그용).
"""
import sys
import xml.etree.ElementTree as ET


def counters(node):
    out = {}
    for c in node.findall("counter"):
        missed, covered = int(c.get("missed")), int(c.get("covered"))
        out[c.get("type")] = (covered, missed + covered)
    return out


def pct(pair):
    covered, total = pair
    return 0.0 if total == 0 else covered * 100.0 / total


def classes(root):
    rows = []
    for pkg in root.findall("package"):
        for cls in pkg.findall("class"):
            c = counters(cls)
            if "LINE" in c:
                rows.append((pct(c["LINE"]), c["LINE"][1], cls.get("name").replace("/", ".")))
    rows.sort()
    for p, lines, name in rows:
        print(f"{p:5.1f}% {lines:5d} {name}")


def main(path, show_classes=False):
    root = ET.parse(path).getroot()
    if show_classes:
        classes(root)
        return
    total = counters(root)
    print("### Spring 시험 커버리지 (단위 + 통합)")
    print()
    print("| 항목 | 비율 | 덮은 수/전체 |")
    print("|---|---|---|")
    for key, label in (("LINE", "줄"), ("BRANCH", "분기"), ("METHOD", "메서드")):
        if key in total:
            print(f"| {label} | {pct(total[key]):.1f}% | {total[key][0]}/{total[key][1]} |")
    rows = []
    for pkg in root.findall("package"):
        c = counters(pkg)
        if "LINE" in c and c["LINE"][1] >= 30:
            rows.append((pct(c["LINE"]), pkg.get("name").replace("/", "."), c["LINE"]))
    rows.sort()
    if rows:
        print()
        print("줄 커버리지가 낮은 패키지 10개 (줄 30개 이상)")
        print()
        print("| 패키지 | 줄 | 덮은 수/전체 |")
        print("|---|---|---|")
        for p, name, (covered, lines) in rows[:10]:
            print(f"| {name} | {p:.1f}% | {covered}/{lines} |")


if __name__ == "__main__":
    main(sys.argv[1], "--classes" in sys.argv[2:])
