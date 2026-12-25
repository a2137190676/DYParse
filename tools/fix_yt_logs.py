import re
p='/storage/emulated/0/MT2/mcp/DYParse/java/com/re/douyinparse/YtParser.java'
src=open(p,encoding='utf-8').read()
# YT_ 开头的 Log.i(TAG,...) → DypLog.i(...)（进用户导出文件）
def repl(m):
    return 'DypLog.i(' + m.group(1)
src2=re.sub(r'Log\.i\(TAG, ("YT_[A-Z_]+)', repl, src)
n=len(re.findall(r'DypLog\.i\("YT_',src2))-len(re.findall(r'DypLog\.i\("YT_',src))
open(p,'w',encoding='utf-8').write(src2)
print('替换条数:',n)
print('剩余 Log.i(TAG,"YT_ :',len(re.findall(r'Log\.i\(TAG, "YT_',src2)))