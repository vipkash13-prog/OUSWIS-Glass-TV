"""Reads `adb shell dumpsys activity top` on stdin and prints facts about the OUSWIS home's views, for remote-test.sh.

  focus.py focus          -> the focused view: "<id or class> <bounds>", or "NONE"
  focus.py visible <id>   -> "yes" if a view with that id is visible (V) along with all its ancestors, else "no"
  focus.py chain          -> the focused view and every ancestor, one per line (for failure reports)
  focus.py rect [id]      -> screen bounds "l t r b" of the focused view (or of the view with that id)
  focus.py kids <id>      -> "<name> <width>x<height>" for each direct child of the view with that id
"""
import re
import sys

LINE = re.compile(r'^(\s*)([\w.$]+)\{([^}]*)\}')


def views(text):
    # Only the OUSWIS activity's hierarchy: from its "ACTIVITY io.ouswis.glasstv/..." header to the next ACTIVITY.
    part = re.split(r'\n\s*ACTIVITY ', text)
    mine = [p for p in part if p.startswith('io.ouswis.glasstv/')]
    if not mine:
        return []
    out = []
    for line in mine[-1].splitlines():
        m = LINE.match(line)
        if not m:
            continue
        indent, cls, body = m.groups()
        tok = body.split()
        if len(tok) < 4:
            continue
        vid = next((t.split('id/', 1)[1] for t in tok if 'id/' in t), '')
        out.append((len(indent), cls, tok[1], tok[2], tok[3], vid))
    return out


def name(v):
    return (v[5] or v[1].split('.')[-1]) + ' ' + v[4]


def box(text):
    """'l,t-r,b' as dumpsys prints a view's bounds; any of them may be negative ('0,-6-84,78')."""
    import re
    m = re.match(r'\s*(-?\d+),(-?\d+)-(-?\d+),(-?\d+)', text)
    return [int(g) for g in m.groups()]


def main():
    vs = views(sys.stdin.read())
    cmd = sys.argv[1]
    if cmd in ('focus', 'chain'):
        for i, v in enumerate(vs):
            if len(v[3]) > 1 and v[3][1] == 'F':
                if cmd == 'focus':
                    print(name(v))
                    return
                chain, depth = [v], v[0]
                for u in reversed(vs[:i]):
                    if u[0] < depth:
                        chain.append(u)
                        depth = u[0]
                for u in chain:
                    print('  ' + name(u) + ' flags=' + u[2])
                return
        print('NONE')
    elif cmd == 'rect':
        want = sys.argv[2] if len(sys.argv) > 2 else None
        for i, v in enumerate(vs):
            hit = (v[5] == want) if want else (len(v[3]) > 1 and v[3][1] == 'F')
            if not hit:
                continue
            # Each view's bounds are relative to its parent: add up the chain.
            chain, depth = [v], v[0]
            for u in reversed(vs[:i]):
                if u[0] < depth:
                    chain.append(u)
                    depth = u[0]
            x = y = 0
            for u in chain[1:]:
                l, t, _, _ = box(u[4])
                x += l; y += t
            l, t, r, b = box(v[4])
            print(x + l, y + t, x + r, y + b)
            return
        print('NONE')
    elif cmd == 'kids':
        for i, v in enumerate(vs):
            if v[5] != sys.argv[2]:
                continue
            for u in vs[i + 1:]:
                if u[0] <= v[0]:
                    break
                depth = min(x[0] for x in vs[i + 1:i + 2])
                if u[0] == depth:
                    l, t, r, b = box(u[4])
                    print(name(u).split(' ')[0], '%dx%d' % (r - l, b - t))
            return
    elif cmd == 'visible':
        want = sys.argv[2]
        stack = []  # (indent, visible)
        for v in vs:
            while stack and stack[-1][0] >= v[0]:
                stack.pop()
            shown = v[2][0] == 'V' and all(s[1] for s in stack)
            stack.append((v[0], shown))
            if v[5] == want:
                print('yes' if shown else 'no')
                return
        print('no')


main()
