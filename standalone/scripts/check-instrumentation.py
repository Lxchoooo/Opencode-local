#!/usr/bin/env python3
import pathlib,sys,xml.etree.ElementTree as E
cases=[]
for path in pathlib.Path(sys.argv[1]).rglob('TEST-*.xml'):
 cases.extend(E.parse(path).getroot().iter('testcase'))
executed=[case for case in cases if case.find('skipped') is None]
failures=[case for case in executed if case.find('failure') is not None or case.find('error') is not None]
print(f'Instrumented cases executed={len(executed)}, failures={len(failures)}, skipped={len(cases)-len(executed)}')
assert executed, 'Runner did not execute any test; Gradle success is insufficient'
assert not failures, 'Instrumented test failure'
