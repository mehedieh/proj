#!/usr/bin/env python3
"""Old vs new priority-mode exposure loop (CameraGLView.priorityStep) against camera lag.
lag = frames until a new exposure is visible on screen, report = frames until the CaptureResult
shows it, slope = contrast of the metered image (old loop metered the LUT-graded preview)."""
import math
def sim(new, slope, latency, report, frames=300, wait=6):
    scene=0.72; exp=1.0; hist=[exp]*40; pending=-1; landedAt=-1; hunting=False; pend=None; out=[]
    for f in range(frames):
        hist.append(exp); shown=hist[-latency]
        lin=scene*shown; metered=0.18*(lin/0.18)**(slope if not new else 1.0)
        if f%4==0:
            err=math.log(0.18/metered)
            if not new:
                r=min(4,max(.25,math.exp(err)**0.45))
                if abs(math.log(r))>0.04: exp*=r
            else:
                ok=True
                if pending>=0:
                    if landedAt<0 and abs(hist[-report]-pend)<=pend*0.04: landedAt=f
                    ok=(landedAt>=0 and f-landedAt>=wait) or f-pending>=30
                    if ok: pending=-1; landedAt=-1
                if ok:
                    e=abs(err)
                    if (not hunting and e<0.17) or (hunting and e<0.07): hunting=False
                    else:
                        hunting=True; exp*=min(4,max(.25,math.exp(err*0.75))); pend=exp; pending=f
        out.append(math.log2(scene*shown/0.18))
    t=out[150:]
    return f"{min(t):+.2f}..{max(t):+.2f} EV"
if __name__ == '__main__':
    for lat,rep in ((6,4),(12,10),(16,13),(20,10)):
        print('lag',lat,'OLD',sim(False,1.6,lat,rep),' NEW',sim(True,1.6,lat,rep))
