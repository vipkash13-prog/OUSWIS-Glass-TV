"""Reads `adb shell dumpsys activity top` on stdin and prints facts about the OUSWIS home's views, for remote-test.sh.

  focus.py focus          -> the focused view: "<id or class> <bounds>", or "NONE"
  focus.py visible <id>   -> "yes" if a view with that id is visible (V) along with all its ancestors, else "no"
"""
import re
import sys

LINE = re.compile(r'^(\s*)([\w.$]+)\{[0-9a-f]+ (\S{9}) (\S{8}) (\S+)(?: #[0-9a-f]+(?: (\S+?))?)?(?: aid=\d+)?\}')


def views(text):
    # Only the OUSWIS activity's hierarchy: from its "ACTIVITY io.ouswis.glasstv/..." header to the next ACTIVITY.
    part = re.split(r'\n\s*ACTIVITY ', text)
    mine = [p for p in part if p.startswith('io.ouswis.glasstv/')]
    if not mine:
        return []
    out = []
    for line in mine[-1].splitlines():
        m = LINE.match(line)
        if m:
            indent, cls, vflags, pflags, bounds, vid = m.groups()
            out.append((len(indent), cls, vflags, pflags, bounds, (vid or '').replace('app:id/', '')))
    return out


def main():
    text = sys.stdin.read()
    vs = views(text)
    if sys.argv[1] == 'focus':
        for _, cls, _, pflags, bounds, vid in vs:
            if pflags[1] == 'F':
                print((vid or cls.split('.')[-1]) + ' ' + bounds)
                return
        print('NONE')
    elif sys.argv[1] == 'visible':
        want = sys.argv[2]
        stack = []  # (indent, visible)
        for indent, _, vflags, _, _, vid in vs:
            while stack and stack[-1][0] >= indent:
                stack.pop()
            shown = vflags[0] == 'V' and all(s[1] for s in stack)
            stack.append((indent, shown))
            if vid == want:
                print('yes' if shown else 'no')
                return
        print('no')


main()
