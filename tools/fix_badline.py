# -*- coding: utf-8 -*-
import io
p = 'java/com/re/douyinparse/MainActivity.java'
lines = io.open(p, encoding='utf-8').read().split(chr(10))
print('bad line:', repr(lines[9728][:50]))
x1 = '             + "' + chr(26032) + chr(22686) + chr(92) + 'n"'
x2 = '             + "' + chr(183) + ' LIVE GIF LINE ' + chr(92) + 'n"'
x3 = '            "' + chr(12304) + 'v2.1.5' + chr(12305) + ' LIVE TITLE ' + chr(92) + 'n"'
lines[9728:9729] = [x1, x2, x3]
io.open(p, 'w', encoding='utf-8').write(chr(10).join(lines))
print('OK placeholder')
