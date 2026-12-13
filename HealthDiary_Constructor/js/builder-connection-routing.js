/* HealthDiary module: Connection graph generation, paths, route rebuild and connection controller.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v80 — obstacle-aware routing + deterministic section routes ================= */
(function(){
    function hdRefreshSectionPorts(){
        document.querySelectorAll('#canvasStage .section-canvas-block').forEach(block=>{
            const sid=Number(block.dataset.sectionId);
            const qs=questions.filter(q=>Number(q.sectionId)===sid);
            const port=block.querySelector('.section-connect-port');
            if(!port)return;
            port.classList.toggle('disabled',qs.length===0);
            port.title=qs.length?'Протянуть связь от раздела':'В разделе нет вопросов';
        });
    }
    const previousRenderNodes=window.renderNodes;
    if(typeof previousRenderNodes==='function'){
        window.renderNodes=function(){
            previousRenderNodes();
            hdRefreshSectionPorts();
        };
        renderNodes=window.renderNodes;
    }
    hdRefreshSectionPorts();
})();


/* ================= v81 — deterministic routed connections + section-to-section rebuild ================= */
(function(){
    const N81=v=>Number(v)||0;
    const Q_CLEAR=22;
    const ROUTE_CLEAR=18;
    /* v258/v259 — зазор до карточки.
       CARD_GAP: ВИДИМАЯ ЛИНИЯ заканчивается в 12 px от левой границы
       карточки-приёмника и под карточку не заходит. Само острие наконечника
       стоит не здесь, а на границе карточки: финальный контроллер (v85, ниже
       в этом файле) рисует головку на отдельном невидимом «несущем» отрезке
       длиной ровно в маркер (ARROW_LEN = 14 user units). Значение 12 px
       оставлено как было — оно меньше длины головки, поэтому линия целиком
       прячется под головкой и не торчит перед ней.
       CARD_DETOUR_MIN: если прямой отрезок пересекает карточку, обход идёт не
       ближе 16 px к её краю (маршрутизатор работает с ROUTE_CLEAR = 18 px). */
    const CARD_GAP=12;
    const CARD_DETOUR_MIN=16;
    /* Подход к приёмнику: финальный горизонтальный отрезок в зазоре
       (CARD_GAP) начинается на APROACH_STUB от конца линии, т.е. в 24 px от
       карточки — за пределами «запретной» зоны маршрутизатора (18 px),
       поэтому сетка видимости может достроить маршрут до этой точки. */
    const APPROACH_STUB=12;

    function qEl81(id){return document.querySelector(`#canvasStage .node[data-id="${id}"]`)}
    function secEl81(id){return document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${id}"]`)}
    function rectPoint81(el,stageRect,side){
        if(!el)return null;
        const r=el.getBoundingClientRect();
        if(side==='right')return {x:(r.right-stageRect.left)/zoom,y:(r.top+r.height/2-stageRect.top)/zoom};
        if(side==='left')return {x:(r.left-stageRect.left)/zoom,y:(r.top+r.height/2-stageRect.top)/zoom};
        return {x:(r.left+r.width/2-stageRect.left)/zoom,y:(r.top+r.height/2-stageRect.top)/zoom};
    }
    function optionPoint81(from,optionIndex,answer,stageRect){
        const q=qEl81(from); if(!q)return null;
        const dots=[...q.querySelectorAll('.port-dot')];
        const d=dots.find(x=>optionIndex!=null ? N81(x.dataset.optionIndex)===N81(optionIndex) : (x.dataset.answer||'')===(answer||''));
        return rectPoint81(d,stageRect,'center');
    }
    function questionRight81(q,wr){
        return rectPoint81(qEl81(q.id),wr,'right')||{x:N81(q.x)+285,y:N81(q.y)+102};
    }
    function questionLeft81(q,wr){
        // IMPORTANT: target is the left border center, never the card body center.
        return rectPoint81(qEl81(q.id),wr,'left')||{x:N81(q.x),y:N81(q.y)+102};
    }
    /* v258: точка, где заканчивается стрелка — CARD_GAP левее левой границы
       карточки, на середине её высоты. Наконечник рисуется в этом зазоре. */
    function questionEnd81(q,wr){
        const p=questionLeft81(q,wr);
        return {x:p.x-CARD_GAP,y:p.y};
    }

    function boxes81(excludeIds=[]){
        const stage=document.getElementById('canvasStage'); if(!stage)return [];
        const wr=stage.getBoundingClientRect();
        const excluded=new Set(excludeIds.map(N81));
        const obs=[];
        stage.querySelectorAll('.node').forEach(el=>{
            const id=N81(el.dataset.id); if(excluded.has(id))return;
            const r=el.getBoundingClientRect();
            obs.push({id,left:(r.left-wr.left)/zoom,right:(r.right-wr.left)/zoom,top:(r.top-wr.top)/zoom,bottom:(r.bottom-wr.top)/zoom});
        });
        return obs;
    }
    function blocks81(excludeSections=[]){
        const stage=document.getElementById('canvasStage'); if(!stage)return [];
        const wr=stage.getBoundingClientRect();
        const excluded=new Set(excludeSections.map(N81));
        const obs=[];
        stage.querySelectorAll('.section-canvas-block').forEach(el=>{
            const id=N81(el.dataset.sectionId); if(excluded.has(id))return;
            const r=el.getBoundingClientRect();
            obs.push({left:(r.left-wr.left)/zoom,right:(r.right-wr.left)/zoom,top:(r.top-wr.top)/zoom,bottom:(r.bottom-wr.top)/zoom});
        });
        return obs;
    }
    function labelBoxes81(excludeSections=[]){
        const stage=document.getElementById('canvasStage'); if(!stage)return [];
        const wr=stage.getBoundingClientRect();
        const excluded=new Set(excludeSections.map(N81));
        const obs=[];
        stage.querySelectorAll('.section-canvas-label').forEach(el=>{
            const block=el.previousElementSibling||el.parentElement;
            const sid=N81(block?.dataset?.sectionId);
            if(excluded.has(sid))return;
            const r=el.getBoundingClientRect();
            obs.push({left:(r.left-wr.left)/zoom,right:(r.right-wr.left)/zoom,top:(r.top-wr.top)/zoom,bottom:(r.bottom-wr.top)/zoom});
        });
        return obs;
    }
    function pointIn81(p,o,c=ROUTE_CLEAR){return p.x>=o.left-c&&p.x<=o.right+c&&p.y>=o.top-c&&p.y<=o.bottom+c}
    function segBlocked81(a,b,obs,c=ROUTE_CLEAR){
        for(const o of obs){
            const l=o.left-c,r=o.right+c,t=o.top-c,bt=o.bottom+c;
            if(Math.abs(a.y-b.y)<0.01 && a.y>=t&&a.y<=bt && Math.max(a.x,b.x)>=l&&Math.min(a.x,b.x)<=r)return true;
            if(Math.abs(a.x-b.x)<0.01 && a.x>=l&&a.x<=r && Math.max(a.y,b.y)>=t&&Math.min(a.y,b.y)<=bt)return true;
        }
        return false;
    }
    function uniqNums81(a){return [...new Set(a.map(v=>Math.round(v*2)/2))].sort((x,y)=>x-y)}
    /* Проверка готовой ортогональной ломаной: ни один отрезок не должен
       проходить по карточке (с запасом pad). Используется как приёмка маршрута
       перед сглаживанием и как условие для отката к гарантированному обходу. */
    function pathClear81(pts,obs,pad){
        if(!pts||pts.length<2)return false;
        for(let i=0;i<pts.length-1;i++){
            if(segBlocked81(pts[i],pts[i+1],obs,pad))return false;
        }
        return true;
    }
    /* v277: зазор маршрутизатора стал параметром. Основной проход по-прежнему
       идёт с ROUTE_CLEAR = 18 px (линии не прижимаются к карточкам), но когда
       между карточками щель уже 18 px, сетка видимости не может сделать ни одного
       хода. Второй, «плотный» проход (clear ≈ 2 px) умеет пройти такую щель: он
       используется только как последний кандидат (см. buildRoute81). */
    function routeManhattan81(a,b,obs,clear=ROUTE_CLEAR){
        // Build a small visibility grid around obstacle edges. The route is deliberately
        // orthogonal first; its corners are rounded later, so it visually reads as a curve.
        if(!obs.length){
            if(Math.abs(a.y-b.y)<2)return [{x:a.x,y:a.y},{x:b.x,y:b.y}];
            const midX=(a.x+b.x)/2;
            return [{x:a.x,y:a.y},{x:midX,y:a.y},{x:midX,y:b.y},{x:b.x,y:b.y}];
        }
        const stage=document.getElementById('canvasStage');
        /* v253: координаты маршрута — немасштабированные (layout) единицы
           стадии. При transform: scale(zoom) clientWidth стадии равен
           «экстент × zoom» и занижает границы на зуме < 100 %; scrollWidth
           возвращает реальный layout-экстент содержимого и от масштаба не
           зависит. */
        const maxW=stage?.scrollWidth||stage?.clientWidth||3000,maxH=stage?.scrollHeight||stage?.clientHeight||1800;
        const xs=uniqNums81([a.x,b.x,...obs.flatMap(o=>[o.left-clear,o.right+clear])]);
        const ys=uniqNums81([a.y,b.y,...obs.flatMap(o=>[o.top-clear,o.bottom+clear])]);
        const inRange=(x,y)=>x>-500&&y>-500&&x<maxW+500&&y<maxH+500;
        const nearestIndex=(arr,v)=>{let bi=0,bd=1e9;arr.forEach((x,i)=>{const d=Math.abs(x-v);if(d<bd){bd=d;bi=i}});return bi};
        const si=nearestIndex(xs,a.x),sj=nearestIndex(ys,a.y),gi=nearestIndex(xs,b.x),gj=nearestIndex(ys,b.y);
        const key=(i,j,d)=>`${i},${j},${d}`;
        const pq=[{i:si,j:sj,d:'',g:0,p:null}];
        const best=new Map(); let goal=null;
        while(pq.length){
            pq.sort((u,v)=>u.g-v.g); const cur=pq.shift();
            const k=key(cur.i,cur.j,cur.d); if(best.has(k)&&best.get(k)<=cur.g)continue; best.set(k,cur.g);
            if(cur.i===gi&&cur.j===gj){goal=cur;break}
            const ns=[[cur.i+1,cur.j,'h'],[cur.i-1,cur.j,'h'],[cur.i,cur.j+1,'v'],[cur.i,cur.j-1,'v']];
            for(const [ni,nj,d] of ns){
                if(ni<0||nj<0||ni>=xs.length||nj>=ys.length)continue;
                const p1={x:xs[cur.i],y:ys[cur.j]},p2={x:xs[ni],y:ys[nj]};
                if(!inRange(p2.x,p2.y)||pointIn81(p2,obs,clear-3)||segBlocked81(p1,p2,obs,clear-1))continue;
                const len=Math.abs(p2.x-p1.x)+Math.abs(p2.y-p1.y);
                const bend=cur.d&&cur.d!==d?90:0;
                pq.push({i:ni,j:nj,d,g:cur.g+len+bend,p:cur});
            }
        }
        if(!goal)return null;
        const pts=[];for(let c=goal;c;c=c.p)pts.push({x:xs[c.i],y:ys[c.j]});pts.reverse();
        const simp=[];for(const p of pts){const n=simp.length;if(n>=2){const p0=simp[n-2],p1=simp[n-1];if((p0.x===p1.x&&p1.x===p.x)||(p0.y===p1.y&&p1.y===p.y)){simp[n-1]=p;continue}}simp.push(p)}
        simp[0]=a;simp[simp.length-1]=b;return simp;
    }
    /* v258: сглаживание угла с оглядкой на карточки. Скругление срезает угол
       внутрь поворота, и при большом радиусе (56 px) кривая уходила под
       соседнюю карточку. Радиус подбирается так, чтобы выборка кривой не
       попадала в карточку (запас CORNER_CLEAR); если не проходит ни один
       вариант — угол остаётся прямым (r = 0), а сама ломаная маршрутизатором
       уже проверена. */
    const CORNER_CLEAR=6;
    function pointNearBoxes81(p,boxes,pad){
        if(!boxes||!boxes.length)return false;
        for(const o of boxes){
            if(p.x>o.left-pad&&p.x<o.right+pad&&p.y>o.top-pad&&p.y<o.bottom+pad)return true;
        }
        return false;
    }
    function cubicPoint81(p0,c1,c2,p1,t){
        const mt=1-t;
        const a=mt*mt*mt,b=3*mt*mt*t,c=3*mt*t*t,d=t*t*t;
        return {x:a*p0.x+b*c1.x+c*c2.x+d*p1.x,y:a*p0.y+b*c1.y+c*c2.y+d*p1.y};
    }
    function cornerRadius81(p,pr,nx,radiusBase,boxes){
        const l1=Math.hypot(p.x-pr.x,p.y-pr.y),l2=Math.hypot(nx.x-p.x,nx.y-p.y);
        const base=Math.min(radiusBase,l1*0.5,l2*0.5);
        if(!boxes||!boxes.length)return base;
        const tries=[base,base*0.62,base*0.34,0];
        for(const r of tries){
            if(r<0.6)return 0;
            const a={x:p.x+(pr.x-p.x)*r/Math.max(l1,1),y:p.y+(pr.y-p.y)*r/Math.max(l1,1)};
            const z={x:p.x+(nx.x-p.x)*r/Math.max(l2,1),y:p.y+(nx.y-p.y)*r/Math.max(l2,1)};
            const c1={x:a.x+(p.x-a.x)*0.5,y:a.y+(p.y-a.y)*0.5};
            const c2={x:z.x+(p.x-z.x)*0.5,y:z.y+(p.y-z.y)*0.5};
            let clear=true;
            for(let s=1;s<8;s++){
                if(pointNearBoxes81(cubicPoint81(a,c1,c2,z,s/8),boxes,CORNER_CLEAR)){clear=false;break}
            }
            if(clear)return r;
        }
        return 0;
    }
    /* v276: laneCorners — углы, которые уже сдвинуты дорожкой (см.
       laneApplyShift81). Радиус скругления 56 px больше шага дорожки (7 px),
       поэтому у двух рёбер, разведённых дорожками, кривые у поворота шли
       навстречу друг другу и «целовались»: линии выглядели слипшимися ровно
       там, где дорожки должны были их развести. У сдвинутого угла радиус
       ограничивается LANE_CORNER_RADIUS — кривая остаётся внутри своей
       дорожки. Ключ угла — его координаты: compress уже отработал, а сдвиг
       больше допуска 0,5 px, поэтому координата и есть идентификатор. */
    const LANE_CORNER_RADIUS=16;
    function pathSmooth81(pts,boxes,laneCorners){
        if(!pts||pts.length<2)return '';
        const cornerKey=p=>p.x.toFixed(1)+','+p.y.toFixed(1);
        // Drop duplicate and collinear neighbours so a corner is only rounded when the
        // line really turns; otherwise the curve gets a useless "flat" kink.
        const clean=[];
        for(const p of pts){
            const last=clean[clean.length-1];
            if(last&&Math.abs(last.x-p.x)<0.5&&Math.abs(last.y-p.y)<0.5)continue;
            const prev=clean[clean.length-2];
            if(prev&&last){
                const collinear=(Math.abs(prev.y-last.y)<0.5&&Math.abs(last.y-p.y)<0.5)||(Math.abs(prev.x-last.x)<0.5&&Math.abs(last.x-p.x)<0.5);
                if(collinear){clean[clean.length-1]=p;continue}
            }
            clean.push(p);
        }
        if(clean.length<2)return '';
        if(clean.length===2)return `M ${clean[0].x.toFixed(1)} ${clean[0].y.toFixed(1)} L ${clean[1].x.toFixed(1)} ${clean[1].y.toFixed(1)}`;
        const radiusBase=56;
        const capped=laneCorners&&laneCorners.size?laneCorners:null;
        let d=`M ${clean[0].x.toFixed(1)} ${clean[0].y.toFixed(1)}`;
        for(let i=1;i<clean.length-1;i++){
            const p=clean[i],pr=clean[i-1],nx=clean[i+1];
            const l1=Math.hypot(p.x-pr.x,p.y-pr.y), l2=Math.hypot(nx.x-p.x,nx.y-p.y);
            const base=capped&&capped.has(cornerKey(p))?Math.min(radiusBase,LANE_CORNER_RADIUS):radiusBase;
            const r=cornerRadius81(p,pr,nx,base,boxes);
            const a={x:p.x+(pr.x-p.x)*r/Math.max(l1,1),y:p.y+(pr.y-p.y)*r/Math.max(l1,1)};
            const z={x:p.x+(nx.x-p.x)*r/Math.max(l2,1),y:p.y+(nx.y-p.y)*r/Math.max(l2,1)};
            const c1={x:a.x+(p.x-a.x)*0.5,y:a.y+(p.y-a.y)*0.5};
            const c2={x:z.x+(p.x-z.x)*0.5,y:z.y+(p.y-z.y)*0.5};
            d+=` L ${a.x.toFixed(1)} ${a.y.toFixed(1)} C ${c1.x.toFixed(1)} ${c1.y.toFixed(1)} ${c2.x.toFixed(1)} ${c2.y.toFixed(1)} ${z.x.toFixed(1)} ${z.y.toFixed(1)}`;
        }
        const e=clean[clean.length-1];d+=` L ${e.x.toFixed(1)} ${e.y.toFixed(1)}`;return d;
    }
    // Section frames are not obstacles, but a link that runs along a frame border
    // keeps a visible gap instead of hugging it. Segments closer than EDGE_GAP to a
    // border are moved to the nearest free side; the opposite side is tried when the
    // near one would push the line into a card or a title.
    const EDGE_GAP=20;
    function edgeClearance81(pts,cardBoxes,titleBoxes){
        if(!pts||pts.length<3)return pts;
        const frames=blocks81([]);
        if(!frames.length)return pts;
        const out=pts.map(p=>({x:p.x,y:p.y}));
        const obstacles=[...cardBoxes,...titleBoxes];
        const blockedSeg=(x1,y1,x2,y2)=>segBlocked81({x:x1,y:y1},{x:x2,y:y2},obstacles,6);
        const tryShift=(i,vertical,coordinate)=>{
            const a1=out[i],b1=out[i+1];
            const nx1=a1.x+(vertical?coordinate-a1.x:0),ny1=a1.y+(vertical?0:coordinate-a1.y);
            const nx2=b1.x+(vertical?coordinate-b1.x:0),ny2=b1.y+(vertical?0:coordinate-b1.y);
            if(blockedSeg(a1.x,a1.y,nx1,ny1)||blockedSeg(b1.x,b1.y,nx2,ny2))return false;
            /* v258: проверяем и сам сдвигаемый отрезок на новом месте. Раньше
               проверялись только перпендикулярные «переходы», поэтому сдвиг
               к границе рамки раздела мог положить отрезок на карточку — так
               линия и заходила под карточку вопроса. */
            if(blockedSeg(nx1,ny1,nx2,ny2))return false;
            a1.x=nx1;a1.y=ny1;b1.x=nx2;b1.y=ny2;
            return true;
        };
        // Pick the nearest free coordinate on either side of the border.
        const settle=(i,vertical,border,sign)=>{
            const candidates=sign>0?[border+EDGE_GAP,border-EDGE_GAP]:[border-EDGE_GAP,border+EDGE_GAP];
            for(const c of candidates){
                if(tryShift(i,vertical,c))return;
            }
        };
        for(let pass=0;pass<2;pass++){
            for(let i=0;i<out.length-1;i++){
                const p=out[i],n=out[i+1];
                const vertical=Math.abs(p.x-n.x)<0.6;
                const horizontal=Math.abs(p.y-n.y)<0.6;
                if(!vertical&&!horizontal)continue;
                // Keep the port stub horizontal and the last approach untouched.
                if(i===0&&horizontal)continue;
                if(i===out.length-2)continue;
                for(const f of frames){
                    if(vertical){
                        const y1=Math.min(p.y,n.y),y2=Math.max(p.y,n.y);
                        if(y2<=f.top-1||y1>=f.bottom+1)continue;
                        const x=out[i].x;
                        if(Math.abs(x-f.left)<EDGE_GAP)settle(i,true,f.left,x>=f.left?1:-1);
                        else if(Math.abs(x-f.right)<EDGE_GAP)settle(i,true,f.right,x>=f.right?1:-1);
                    }else{
                        const x1=Math.min(p.x,n.x),x2=Math.max(p.x,n.x);
                        if(x2<=f.left-1||x1>=f.right+1)continue;
                        const y=out[i].y;
                        if(Math.abs(y-f.top)<EDGE_GAP)settle(i,false,f.top,y>=f.top?1:-1);
                        else if(Math.abs(y-f.bottom)<EDGE_GAP)settle(i,false,f.bottom,y>=f.bottom?1:-1);
                    }
                }
            }
        }
        return out;
    }
    // A segment that slips through the gap between two sections should run in the
    // middle of that gap, not along the bottom border of the section above.
    function centerInCorridor81(pts,cardBoxes,titleBoxes){
        if(!pts||pts.length<3)return pts;
        const frames=blocks81([]);
        if(frames.length<2)return pts;
        const out=pts.map(p=>({x:p.x,y:p.y}));
        const obstacles=[...cardBoxes,...titleBoxes];
        const blockedSeg=(x1,y1,x2,y2)=>segBlocked81({x:x1,y:y1},{x:x2,y:y2},obstacles,6);
        const shift=(i,vertical,coordinate)=>{
            const a1=out[i],b1=out[i+1];
            const nx1=a1.x+(vertical?coordinate-a1.x:0),ny1=a1.y+(vertical?0:coordinate-a1.y);
            const nx2=b1.x+(vertical?coordinate-b1.x:0),ny2=b1.y+(vertical?0:coordinate-b1.y);
            // Validate the segment in its new place; the transition corridor belongs
            // to the neighbouring segments and often crosses a section title.
            if(blockedSeg(nx1,ny1,nx2,ny2))return false;
            a1.x=nx1;a1.y=ny1;b1.x=nx2;b1.y=ny2;
            return true;
        };
        for(let i=0;i<out.length-1;i++){
            const p=out[i],n=out[i+1];
            const vertical=Math.abs(p.x-n.x)<0.6;
            const horizontal=Math.abs(p.y-n.y)<0.6;
            if(!vertical&&!horizontal)continue;
            if(i===0&&horizontal)continue;
            if(i===out.length-2)continue;
            if(horizontal){
                const x1=Math.min(p.x,n.x),x2=Math.max(p.x,n.x);
                const y=out[i].y;
                let above=null,below=null;
                for(const f of frames){
                    const overlap=Math.min(x2,f.right)-Math.max(x1,f.left);
                    if(overlap<10)continue;
                    if(f.bottom<=y+EDGE_GAP&&(!above||f.bottom>above.bottom))above=f;
                    if(f.top>=y-EDGE_GAP&&(!below||f.top<below.top))below=f;
                }
                if(above&&below&&above.bottom<below.top){
                    const gap=below.top-above.bottom;
                    // Only narrow gaps are centred; in wide open space the line keeps
                    // the standard border offset from edgeClearance81.
                    if(gap<=60){
                        const mid=(above.bottom+below.top)/2;
                        if(Math.abs(mid-y)>=2)shift(i,false,mid);
                    }
                }
            }else{
                const y1=Math.min(p.y,n.y),y2=Math.max(p.y,n.y);
                const x=out[i].x;
                let left=null,right=null;
                for(const f of frames){
                    const overlap=Math.min(y2,f.bottom)-Math.max(y1,f.top);
                    if(overlap<10)continue;
                    if(f.right<=x+EDGE_GAP&&(!left||f.right>left.right))left=f;
                    if(f.left>=x-EDGE_GAP&&(!right||f.left<right.left))right=f;
                }
                if(left&&right&&left.right<right.left){
                    const gap=right.left-left.right;
                    if(gap<=60){
                        const mid=(left.right+right.left)/2;
                        if(Math.abs(mid-x)>=2)shift(i,true,mid);
                    }
                }
            }
        }
        return out;
    }
    // The 26px approach column before the target can itself sit next to a frame
    // border; move the column to a free side so the last vertical run keeps a gap.
    function clearApproachColumn(approach,b){
        const frames=blocks81([]);
        let x=approach.x;
        for(const f of frames){
            if(b.y<f.top-1||b.y>f.bottom+1)continue;
            if(Math.abs(x-f.left)<EDGE_GAP){
                const inside=f.left+EDGE_GAP;
                x=inside<b.x-8?inside:f.left-EDGE_GAP;
            }else if(Math.abs(x-f.right)<EDGE_GAP){
                const inside=f.right-EDGE_GAP;
                x=inside<b.x-8?inside:f.right+EDGE_GAP;
            }
        }
        return {x,y:approach.y};
    }
    /* v264 — гарантированный ортогональный обход. Используется только когда
       сетка видимости не нашла маршрут: выходить из карточки вправо, обойти
       ЛОКАЛЬНЫЕ препятствия по вертикали, вернуться горизонтально в колонку
       подхода (24 px слева от карточки-приёмника) и спуститься в зазор
       CARD_GAP. Ни один отрезок такой ломаной не проходит по карточке.
       Что было не так (баг «странные пути»): обход строился за ПРАВЫМ краем
       самой правой карточки холста и за верхним/нижним краем самой верхней и
       самой нижней карточки. На холсте из нескольких разделов это давало петлю
       длиной в экран вокруг всего рисунка телефонной трубкой — при том что
       между карточками был свободный прямой проход. Теперь коридор обхода
       считается только по карточкам, которые реально лежат между a и b. */
    function detourAroundCards81(a,b,approach,obs){
        const pad=Math.max(CARD_DETOUR_MIN,22);
        /* Карточки, пересекающие вертикальную полосу между началом и концом:
           только они мешают пройти «насквозь» и задают правую границу обхода. */
        const bandTop=Math.min(a.y,b.y)-pad, bandBottom=Math.max(a.y,b.y)+pad;
        const local=obs.filter(o=>o.bottom>=bandTop&&o.top<=bandBottom);
        const right=Math.max(a.x+52,b.x+pad,...local.map(o=>o.right+pad));
        /* Для выбора свободной горизонтали важны карточки в полосе, которую
           обход реально пересекает по горизонтали (от a.x до right). */
        const left=Math.min(a.x,right)-pad;
        const inRow=obs.filter(o=>o.right>=left&&o.left<=right+pad);
        const above=Math.min(a.y,b.y,...inRow.map(o=>o.top-pad));
        const below=Math.max(a.y,b.y,...inRow.map(o=>o.bottom+pad));
        const midY=(a.y+b.y)/2;
        const yCorridor=Math.abs(midY-above)<=Math.abs(below-midY)?above:below;
        return [
            {x:a.x,y:a.y},
            {x:right,y:a.y},
            {x:right,y:yCorridor},
            {x:approach.x,y:yCorridor},
            {x:approach.x,y:b.y},
            {x:b.x,y:b.y}
        ];
    }
    /* Ломаная без повторных и лежащих на одной прямой точек. Первая и последняя
       точки (порт и острие наконечника) сохраняются всегда — это «якоря» связи. */
    function compress81(pts){
        if(!Array.isArray(pts)||!pts.length)return [];
        if(pts.length<3)return pts.map(p=>({x:p.x,y:p.y}));
        const out=[{x:pts[0].x,y:pts[0].y}];
        for(let i=1;i<pts.length-1;i++){
            const p=pts[i], last=out[out.length-1];
            if(Math.abs(last.x-p.x)<0.5&&Math.abs(last.y-p.y)<0.5)continue;
            out.push({x:p.x,y:p.y});
        }
        const end=pts[pts.length-1];
        out.push({x:end.x,y:end.y});
        for(let i=1;i<out.length-1;){
            const p0=out[i-1],p1=out[i],p2=out[i+1];
            const collinear=(Math.abs(p0.x-p1.x)<0.5&&Math.abs(p1.x-p2.x)<0.5)||(Math.abs(p0.y-p1.y)<0.5&&Math.abs(p1.y-p2.y)<0.5);
            if(collinear)out.splice(i,1); else i++;
        }
        return out;
    }
    function pathLength81(pts){
        let sum=0;
        for(let i=0;i<pts.length-1;i++)sum+=Math.abs(pts[i+1].x-pts[i].x)+Math.abs(pts[i+1].y-pts[i].y);
        return sum;
    }
    /* Маршрут не должен проходить по собственной карточке-источнику и по
       карточке-приёмнику. Первый отрезок (от порта варианта ответа, который
       стоит внутри карточки) и последний (12 px зазора наконечника) —
       исключения: они касаются этих карточек по определению. */
    function ownCardsClear81(full,own){
        if(!own||!own.length||full.length<4)return true;
        for(let i=1;i<full.length-2;i++){
            if(segBlocked81(full[i],full[i+1],own,4))return false;
        }
        return true;
    }
    /* v270: линия и наконечник не должны попадать внутрь СВОЕЙ карточки.
       v270 переносит старт ребра на правую границу карточки, поэтому первый
       отрезок выходит наружу, и единственная возможная «обратная» залётная
       линия — маршрут, который уходит влево-внутрь или возвращается на поле
       карточки. Проверка идёт по ВНУТРЕННОСТИ прямоугольника (граница не
       считается): отрезок вдоль границы касается карточки, но не заходит на
       неё. AXIS_EPS терпит квантование сетки маршрутизатора (0,5 px). */
    const AXIS_EPS=0.75;
    function segCrossesBox81(a,b,o){
        const l=o.left,r=o.right,t=o.top,bt=o.bottom;
        if(Math.abs(a.y-b.y)<=AXIS_EPS){
            const y=(a.y+b.y)/2;
            if(!(y>t&&y<bt))return false;
            const lo=Math.min(a.x,b.x),hi=Math.max(a.x,b.x);
            return hi>l+0.6&&lo<r-0.6;
        }
        if(Math.abs(a.x-b.x)<=AXIS_EPS){
            const x=(a.x+b.x)/2;
            if(!(x>l&&x<r))return false;
            const lo=Math.min(a.y,b.y),hi=Math.max(a.y,b.y);
            return hi>t+0.6&&lo<bt-0.6;
        }
        const mx=(a.x+b.x)/2,my=(a.y+b.y)/2;
        return mx>l+0.6&&mx<r-0.6&&my>t+0.6&&my<bt-0.6;
    }
    function sourceClear81(full,srcCard,startOnRight){
        if(!srcCard||!startOnRight||full.length<2)return true;
        for(let i=1;i<full.length-1;i++){
            if(segCrossesBox81(full[i],full[i+1],srcCard))return false;
        }
        return true;
    }
    /* v270: то же для карточки-приёмника. Ни один отрезок не имеет права идти
       по её полю: короткий зазор наконечника (APPROACH_STUB = 12 px) подходит к
       границе снаружи и внутренность не пересекает, а «ленивый» маршрут «вниз и
       длинный горизонтальный отрезок в острие» пересекает — он и давал линию,
       уходящую под карточку с её правой стороны. */
    function targetClear81(full,tgtCard){
        if(!tgtCard||full.length<2)return true;
        for(let i=0;i<full.length-1;i++){
            if(segCrossesBox81(full[i],full[i+1],tgtCard))return false;
        }
        return true;
    }
    /* v278 — «под целью» запрещено: линия обходит карточку-приёмник ТОЛЬКО
       сверху.
       targetClear81 бракует маршрут, входящий в ПОЛЕ приёмника, но пропускает
       маршрут, который проходит ПОД ним: горизонталь ниже target.bottom в
       полосе ширины карточки внутренность не пересекает. Именно так и выглядел
       дефект — ребро из нижнего или соседнего ряда поднималось к левой границе
       цели, идя под её нижней границей, и читалось как связь с карточкой ниже.
       Здесь измеряется ровно эта зона: полоса X карточки и Y глубже
       (target.bottom − 2). Ноль — маршрут под целью не идёт; любое попадание
       бракует кандидата и добавляет вес в последнем откате.
       Допуск 2 px — тот же, что у замеров маршрута в проверках: линия, идущая
       РОВНО по нижней границе, тоже считается «под карточкой». */
    const UNDER_TOLERANCE=2;
    /* «Поводок» — первый отрезок от порта варианта ответа (он стоит ВНУТРИ
       карточки) до правой границы карточки-источника плюс 24 px выноса. Он
       примыкает к источнику по замыслу и к обходу приёмника отношения не имеет;
       когда источник стоит в полосе X приёмника (типичный случай «цель выше в
       том же столбце»), его поводок формально попадал в «зону под целью».
       Поэтому точки внутри карточки-источника и 24-px выноса справа из проверки
       исключаются. */
    const LEASH_SLACK=24;
    function inLeash81(p,srcCard){
        if(!srcCard||!p)return false;
        return p.x>srcCard.left-1&&p.x<srcCard.right+LEASH_SLACK&&p.y>srcCard.top-1&&p.y<srcCard.bottom+1;
    }
    function underTargetHits81(full,tgtCard,srcCard){
        if(!tgtCard||!Array.isArray(full)||full.length<2)return 0;
        const l=tgtCard.left,r=tgtCard.right,yMax=tgtCard.bottom-UNDER_TOLERANCE;
        const mid=(p,n)=>({x:(p.x+n.x)/2,y:(p.y+n.y)/2});
        let hits=0;
        for(let i=0;i<full.length-1;i++){
            const p=full[i],n=full[i+1];
            const c=mid(p,n);
            if(inLeash81(c,srcCard)||inLeash81(p,srcCard))continue;
            if(Math.abs(p.y-n.y)<=AXIS_EPS){
                const y=(p.y+n.y)/2;
                if(!(y>yMax))continue;
                const lo=Math.min(p.x,n.x),hi=Math.max(p.x,n.x);
                if(hi>l+0.6&&lo<r-0.6)hits+=1;
            }else if(Math.abs(p.x-n.x)<=AXIS_EPS){
                const x=(p.x+n.x)/2;
                if(!(x>l+0.6&&x<r-0.6))continue;
                if(Math.max(p.y,n.y)>yMax)hits+=1;
            }
        }
        return hits;
    }
    /* v277: проверка «по внутренности» без запаса. pathClear81/ownCardsClear81
       отталкивают линию от карточки на 6 и 4 px — для узкой щели между
       карточками (7–12 px) это физически невыполнимо, хотя пройти по щели,
       ничего не задев, можно. Этой проверке достаточно, чтобы ни один отрезок
       не входил внутрь прямоугольника (граница не считается). */
    function interiorClear81(full,boxes){
        if(!full||full.length<2)return true;
        for(let i=0;i<full.length-1;i++){
            for(const o of boxes||[]){
                if(segCrossesBox81(full[i],full[i+1],o))return false;
            }
        }
        return true;
    }
    /* v277: цена «плохого» маршрута — число отрезков, входящих в поля карточек.
       Нужна для последнего отката: раньше в него уходил последний кандидат
       БЕЗ проверок (и ложился прямо на карточку-приёмник). */
    function routePenalty81(full,boxes){
        let miss=0;
        for(let i=0;i<full.length-1;i++){
            for(const o of boxes||[]){
                if(segCrossesBox81(full[i],full[i+1],o))miss+=1;
            }
        }
        return miss;
    }
    /* Маршрут как ломаная: без сглаживания, чтобы дорожки (v264) могли сдвигать
       отдельные отрезки, не разбирая кривые. */
    function buildRoute81(a,b,sourceId=null,targetId=null,sourceSectionId=null,targetSectionId=null,options=null){
        if(!a||!b)return null;
        const opts=options||{};
        /* Пакетный маршрут (routeBatch81) передаёт уже измеренные карточки:
           геометрия холста за один проход одна и та же, а boxes81() — это
           querySelectorAll + getBoundingClientRect по всем карточкам. */
        const qBoxes=Array.isArray(opts.cardBoxes)?opts.cardBoxes:boxes81([]);
        /* v264: препятствия — ТОЛЬКО карточки вопросов.
           Рамка раздела препятствием не была и раньше (это прозрачный
           контейнер), а вот подпись раздела (.section-canvas-label) была, и это
           оказалось второй причиной «крюков»: подпись стоит в левом верхнем
           углу рамки, ровно там, где проходит колонка подхода (24 px левее
           левой карточки раздела). Из-за этого линия, которой нужно было
           спуститься в приёмник сверху, не могла пройти по колонке подхода и
           уходила обходить подпись по свободной вертикали сбоку — а потом
           прижималась к рамке. Подпись — это подпись: пересечь её линией
           значительно дешевле, чем сделать петлю через полхолста. */
        const qObs=qBoxes;
        const lObs=[];
        const obs=[...qObs];
        /* v258: b — точка острия наконечника, уже в зазоре CARD_GAP от карточки
           (questionEnd81). Подход к ней — вертикальный/горизонтальный отрезок,
           который начинается на APPROACH_STUB левее острия, т.е. за пределами
           зоны маршрутизатора вокруг карточки-приёмника. */
        /* v264: колонка подхода — ровно b.x - APPROACH_STUB (24 px от левой
           границы приёмника). Раньше clearApproachColumn дополнительно
           отодвигала её на 20 px от рамки раздела; из-за этого подъём/спуск к
           карточке уходил наружу рамки, а последний отрезок перед наконечником
           растягивался на 40+ px и совпадал у всех рёбер, входящих в ту же
           карточку. Функция оставлена для легаси-отрисовки routeSection81. */
        const approach={x:b.x-APPROACH_STUB,y:b.y};
        const srcCard=qBoxes.find(o=>N81(o.id)===N81(sourceId))||null;
        const tgtCard=qBoxes.find(o=>N81(o.id)===N81(targetId))||null;
        /* v264 — главная причина «крюков». Порт варианта ответа (.port-dot)
           стоит ВНУТРИ карточки, ~25 px от её правого края. Старт маршрута
           (a.x + 24) оказывался внутри 18-px «зоны отталкивания» собственной
           карточки, поэтому у сетки видимости не было ни одного легального
           первого хода: routeManhattan81 возвращал null, и в разметку уходил
           аварийный обход вокруг ВСЕХ карточек холста. Отсюда и исключение
           карточки-источника из препятствий поиска.
           v270: старт ребра теперь стоит РОВНО на правой границе карточки
           (optionExitPoint) и «поводок» выносит его наружу, за 18-px зону, —
           поэтому собственную карточку можно и НУЖНО снова считать
           препятствием: иначе сетка видимости проводит линию сквозь неё
           (по полю карточки), линия появляется из левого края карточки вместо
           правого, а на масштабе это читается как «стрелка начинается внутри
           карточки». Кривую обхода по-прежнему прокладывает сетка: вниз/вверх за
           пределами карточки, затем в колонку подхода приёмника. */
        let start={x:a.x+24,y:a.y};
        if(srcCard&&a.x>=srcCard.left-1&&a.x<=srcCard.right+1){
            const outside=srcCard.right+ROUTE_CLEAR+6;
            if(start.x<outside)start={x:outside,y:a.y};
        }
        const routeObs=obs;
        const strictObs=qBoxes.filter(o=>N81(o.id)!==N81(sourceId)&&N81(o.id)!==N81(targetId));
        const own=[srcCard,tgtCard].filter(Boolean);
        /* Кандидаты: «поздний поворот» (сначала по горизонтали на колонку
           подхода, потом вертикально — угол ближе к приёмнику), зеркальный
           вариант, «сырой» кратчайший маршрут сетки, его косметическая
           редакция (зазор до рамок разделов и центрирование в коридоре) и
           аварийный обход. Приоритет — самый КОРОТКИЙ приемлемый путь.
           Раньше косметическая редакция пробовалась ПЕРВОЙ и принималась без
           проверки длины: линия делала крюк вокруг свободного места, а её
           сдвиг «на 20 px от рамки» сводил все рёбра ряда на одну вертикаль
           (все они приходили в одну и ту же колонку сетки) — то есть был и
           крюк, и слипшиеся стрелки сразу.
           Зачем «поздний поворот»: у рёбер из одного ряда вертикальный спуск
           оказывается в КОЛОНКЕ ПОДХОДА приёмника (24 px от его левой границы),
           а не в произвольной колонке посередине. Последний отрезок перед
           карточкой тогда короткий (12 px), а общая вертикаль — средний
           отрезок, который умеет разводить resolveLanes81. */
        /* v276 — ребро в карточку ИЗ РЯДА НИЖЕ обходит карточку-источник СНИЗУ.
           Что было не так. У ребра «вниз» источник и приёмник стоят в разных
           рядах, а приёмник часто левее источника. Тогда «поздний поворот»
           (горизонталь на уровне порта источника) режет свою же строку —
           кандидат бракуется, сетка видимости ищет обход и находит его СВЕРХУ
           (выйти вверх, пройти над рядом, вернуться в колонку подхода) или
           сбоку с «крюком». Линия, проходящая над карточкой-источником, читается
           как связь с карточкой выше, а крюк — как ошибка маршрута.
           Что вместо. Если приёмник целиком ниже источника (target.top >
           source.bottom), предпочтительный кандидат строится так:
             1. выйти из правой границы карточки (точка порта a);
             2. отойти вправо на ROW_STEP = 24 px (20–28 px от границы);
             3. спуститься ниже нижней границы источника на ROW_CLEAR = 16 px
                (14–18 px) — под своей карточкой линия не идёт;
             4. пройти горизонтально в колонку подхода приёмника (b.x − 12);
             5. войти в левую границу с зазором CARD_GAP = 12 px, острие — на
                самой границе (отдельный несущий отрезок, v259).
           Горизонталь шага 4 идёт в 16 px ПОД рядом источника: карточки этого
           ряда (bottom ≈ источника) она не задевает, поэтому обход не
           превращается в петлю вокруг всего раздела. Кандидат проходит те же
           проверки, что и остальные (не пересекать свою и чужую карточку, не
           брать начало влево), и получает приоритет 0 — при равной годности он
           побеждает «верхние» и «боковые» маршруты. Если под источником
           прохода нет (чужая карточка, приёмник вплотную), кандидат
           отбраковывается, и работает прежний выбор по длине. */
        const ROW_STEP=24;
        const ROW_CLEAR=16;
        const descending=!!(srcCard&&tgtCard&&tgtCard.top>srcCard.bottom+1);
        const candidates=[];
        if(descending){
            const outX=Math.max(start.x,srcCard.right+ROW_STEP);
            const underY=srcCard.bottom+ROW_CLEAR;
            if(underY<approach.y-2){
                candidates.push({pts:[{x:a.x,y:a.y},{x:outX,y:a.y},{x:outX,y:underY},{x:approach.x,y:underY},{x:approach.x,y:approach.y}],cosmetic:false,under:true,priority:0});
            }
        }
        const hv=[{x:start.x,y:start.y},{x:approach.x,y:start.y},{x:approach.x,y:approach.y}];
        const vh=[{x:start.x,y:start.y},{x:start.x,y:approach.y},{x:approach.x,y:approach.y}];
        candidates.push({pts:hv,cosmetic:false,priority:1});
        if(Math.abs(approach.x-start.x)>1&&Math.abs(approach.y-start.y)>1)candidates.push({pts:vh,cosmetic:false,priority:1});
        const route=routeManhattan81(start,approach,routeObs);
        if(route)candidates.push({pts:route,cosmetic:false,priority:1});
        candidates.push({pts:detourAroundCards81(a,b,approach,obs),cosmetic:false,fallback:true,priority:1});
        /* v277 — КАРТОЧКА-ПРИЁМНИК КАК ПРЕПЯТСТВИЕ, У КОТОРОГО ЕСТЬ ОБХОД.
           targetClear81 отбраковывала маршрут, входящий в поле приёмника, но
           запасного варианта у неё не было: если все «правильные» кандидаты
           упирались в соседнюю карточку ряда, в силу вступал последний кандидат
           БЕЗ проверок — и линия ложилась прямо на карточку-приёмник. Типичный
           случай: источник в том же ряду, приёмник правее, а старт ребра
           (правая граница источника + 24 px) попадает в 18-px зону отталкивания
           соседней карточки — сетка видимости не может сделать ни одного хода.
           Что добавлено (приоритет выше номер = хуже, поэтому уже найденные
           хорошие маршруты не меняются — новые включаются только когда старых
           валидных нет):
             • priority 2 — коридор НАД приёмником с отступом TARGET_CLEAR:
               выйти из источника, уйти вертикально в этот коридор, пройти по нему
               в колонку подхода (24 px левее приёмника) и войти в левую границу.
               Два варианта — уход вправо за приёмник и вертикальный уход сразу;
             • priority 3 — сетка видимости с плотным зазором 2 px: она проходит
               узкую щель между карточками, где 18 px не помещается. Приёмка для
               неё — «не входить внутрь прямоугольника» (interiorClear81).
           v278: коридоров вокруг приёмника два больше нет. Нижний коридор
           (target.bottom + TARGET_CLEAR) убран совсем: он и давал линию,
           проходящую под карточкой, к которой она идёт. Из двух коридоров
           выбирался ближайший к точке входа, поэтому «под целью» выигрывал у
           «над целью» всякий раз, когда источник был ниже приёмника. Теперь
           подход к приёмнику строится только по верхнему коридору
           (target.top − TARGET_CLEAR = 16 px, требования 14–18 px), а любой
           маршрут, проходящий под целью, бракуется проверкой underTargetHits81
           (см. приёмку кандидатов ниже). Если сверху проход физически закрыт,
           остаются боковые обходы без прохода под целью — их находит сетка
           видимости. */
        const TARGET_CLEAR=16;
        if(tgtCard){
            const corridorY=tgtCard.top-TARGET_CLEAR;
            const rightX=Math.max(start.x,tgtCard.right+TARGET_CLEAR);
            candidates.push({pts:[{x:start.x,y:start.y},{x:rightX,y:start.y},{x:rightX,y:corridorY},{x:approach.x,y:corridorY},{x:approach.x,y:approach.y}],cosmetic:false,priority:2,corridor:true});
            candidates.push({pts:[{x:start.x,y:start.y},{x:start.x,y:corridorY},{x:approach.x,y:corridorY},{x:approach.x,y:approach.y}],cosmetic:false,priority:2,corridor:true});
        }
        /* v278: сетка видимости, которой ЗАПРЕЩЕНО проходить ниже нижней границы
           приёмника в полосе его ширины. Обычная сетка (выше) ищет кратчайший
           обход и в плотной раскладке честно находит «под карточкой»: это ближе,
           чем над ней. Такой маршрут теперь бракуется (underTargetHits81), и без
           этого кандидата не оставалось ни одного законного варианта — срабатывал
           аварийный откат, и линия всё равно шла под целью (или по чужой
           карточке). Здесь та же сетка, но с искусственной «стеной» под целью:
           единственный разрешённый обход — сверху (либо сбоку, но не ниже
           target.bottom). Слой стены ниже цели бесконечен, поэтому сетка не может
           проскользнуть в полосе X цели под её низ. */
        if(tgtCard){
            const stageEl=document.getElementById('canvasStage');
            const floorY=(stageEl?.scrollHeight||1800)+1000;
            const wall={left:tgtCard.left,right:tgtCard.right,top:tgtCard.bottom-UNDER_TOLERANCE,bottom:floorY};
            const above=routeManhattan81(start,approach,[...routeObs,wall]);
            if(above)candidates.push({pts:above,cosmetic:false,priority:1,wall:true});
        }
        const tight=routeManhattan81(start,approach,qObs,2);
        if(tight)candidates.push({pts:tight,cosmetic:false,priority:3,tight:true});
        let best=null;
        const trace=Array.isArray(window.__hdRouteDebugLog)?[]:null;
        /* v270: старт ребра от карточки стоит РОВНО на её правой границе
           (optionExitPoint / point(node,'right')), поэтому первый отрезок
           маршрута не имеет права уходить ВЛЕВО и ни один отрезок не имеет права
           возвращаться на поле своей карточки. Раньше такой маршрут проходил
           проверки: карточка-источник была исключена из препятствий поиска
           (v264), «поводок» a→start и обратный ход схлопывались compress81 в
           один отрезок, а ownCardsClear81 не смотрит ни первый отрезок, ни
           ломаную из четырёх точек вообще. В итоге у ребра «вниз» из правой
           карточки ряда линия проводилась горизонтально сквозь свою же карточку:
           снаружи это выглядело как линия, начинающаяся не на правом краю, а
           где-то внутри карточки (её видимый «хвост»), а граница и наконечник
           переставали быть единственными точками касания. Теперь такой кандидат
           бракуется. */
        for(const candidate of candidates){
            const full=compress81([a,...candidate.pts.map(p=>({x:p.x,y:p.y})),b]);
            const startOnRight=!!srcCard&&Math.abs(a.x-srcCard.right)<=1.5;
            const leftwardStart=startOnRight&&full.length>1&&full[1].x<a.x-0.5;
            const srcClear=sourceClear81(full,srcCard,startOnRight);
            const tgtClear=targetClear81(full,tgtCard);
            /* v278: маршрут под карточкой-приёмником недопустим — подход к
               приёмнику только сверху (см. underTargetHits81). */
            const underHits=underTargetHits81(full,tgtCard,srcCard);
            /* v277: «плотный» кандидат (priority 3) проходит узкую щель, поэтому
               меряется другим аршином — не «зазор 6 px до чужой карточки», а «ни
               одного отрезка внутри прямоугольника» (свои карточки тоже). */
            const loosen=!!candidate.tight;
            const clear=loosen?interiorClear81(full,[...strictObs,...own]):pathClear81(full,strictObs,6);
            const ownClear=loosen?true:ownCardsClear81(full,own);
            const len=pathLength81(full);
            const priority=candidate.priority==null?1:candidate.priority;
            if(trace)trace.push({cosmetic:!!candidate.cosmetic,fallback:!!candidate.fallback,under:!!candidate.under,corridor:!!candidate.corridor,tight:!!candidate.tight,priority,clear,ownClear,leftwardStart,srcClear,tgtClear,underHits,len:Math.round(len),pts:full.length});
            if(leftwardStart||!srcClear||!tgtClear)continue;
            if(underHits)continue;
            if(!clear)continue;
            if(!ownClear)continue;
            /* v276: приоритет кандидата — раньше длины. «Под карточкой» (0)
               побеждает «над карточкой» и боковой обход (1), иначе короткий
               верхний маршрут вытеснял бы правильный нижний. Внутри одной
               ступени приоритета по-прежнему выигрывает самый короткий путь. */
            if(!best||priority<best.priority||(priority===best.priority&&len<best.len-0.5))
                best={pts:full,len,priority,cosmetic:candidate.cosmetic,under:!!candidate.under};
        }
        /* Косметическая редакция (зазор до рамок разделов) из выбора убрана:
           сетка видимости и так не кладёт линии на рамку (все её координаты —
           края карточек ±18 px, а рамка отстоит от карточки на 36 px), зато
           сдвиг «на 20 px от рамки» уводил все рёбра ряда в одну и ту же
           побочную вертикаль и делал путь длиннее — это и был «крюк».
           Функции edgeClearance81/centerInCorridor81 остались для легаси-
           отрисовки routeSection81. */
        if(!best){
            /* v277: ни один кандидат не прошёл приёмку. Раньше в этом случае
               брался ПОСЛЕДНИЙ кандидат как есть — обычно это был обход, и он
               ложился линией прямо на карточку-приёмник (её поле закрашено
               выше SVG, поэтому линия «пропадала под карточкой»). Теперь из
               всех построенных ломаных выбирается та, у которой меньше всего
               отрезков внутри полей карточек.
               v278: отрезки ПОД карточкой-приёмником весят больше, чем любой
               заход на чужое поле (×4 к цене): даже в аварийном откате линия
               должна обойти приёмник сверху или сбоку, но не под ним. */
            let least=null;
            for(const candidate of candidates){
                const full=compress81([a,...candidate.pts.map(p=>({x:p.x,y:p.y})),b]);
                const underHits=underTargetHits81(full,tgtCard,srcCard);
                const penalty=routePenalty81(full,qObs)+underHits*4;
                if(!least||penalty<least.penalty)least={pts:full,penalty,underHits};
            }
            best={pts:least.pts,len:pathLength81(least.pts),cosmetic:false,priority:4,under:false,underTarget:least.underHits>0};
        }
        if(trace)window.__hdRouteDebugLog.push({a,b,start,approach,descending,cands:trace,chosen:{len:Math.round(best.len),under:!!best.under,underTarget:!!best.underTarget,priority:best.priority,pts:best.pts}});
        return {pts:best.pts,boxes:qBoxes,own,len:best.len,under:!!best.under,underTarget:!!best.underTarget,descending};
    }
    function routed81(a,b,sourceId=null,targetId=null,sourceSectionId=null,targetSectionId=null){
        const built=buildRoute81(a,b,sourceId,targetId,sourceSectionId,targetSectionId);
        if(!built)return '';
        return pathSmooth81(built.pts,built.boxes);
    }

    /* ================= v264 — дорожки: рёбра не идут по одному отрезку ======
       Маршрутизатор строит каждое ребро независимо, поэтому два ребра в общем
       коридоре (например, два вопроса из одного ряда ведут в раздел ниже)
       получали одну и ту же вертикаль и сливались в одну линию — на холсте не
       отличить, какое ребро куда идёт.
       Что делает resolveLanes81 (после построения всех путей, батчем):
         1) группирует отрезки по (ориентация, координата с точностью 2 px) и
            диапазону: в одну группу попадают только реально наложившиеся
            отрезки (перекрытие ≥ 8 px);
         2) внутри группы упорядочивает рёбра по порядку правил; первое
            остаётся на месте, следующие получают дорожки +7, −7, +14, −14 px;
         3) сдвигается только СРЕДНИЙ отрезок ломаной: его концы общие с
            перпендикулярными соседями, поэтому соседи просто удлиняются, а
            ортогональность, порты и наконечники не ломаются. Первый отрезок
            (порт) и последний (зазор наконечника) не двигаются никогда;
         4) сдвиг проверяется на пересечение с карточками и границы холста —
            если дорожка занята, берётся следующая.
       Пересечения под углом остаются как были: они читаются как переход, а не
       как слипшееся ребро. */
    const LANE_STEP=7;
    const LANE_OFFSETS=[LANE_STEP,-LANE_STEP,2*LANE_STEP,-2*LANE_STEP];
    const LANE_TOLERANCE=2;
    const LANE_MIN_OVERLAP=8;
    function laneSegments81(items){
        const list=[];
        items.forEach((item,idx)=>{
            if(!item||!Array.isArray(item.pts))return;
            const pts=item.pts;
            const count=pts.length-1;
            for(let i=0;i<count;i++){
                const p=pts[i],n=pts[i+1];
                const vertical=Math.abs(p.x-n.x)<0.6;
                const horizontal=Math.abs(p.y-n.y)<0.6;
                if(!vertical&&!horizontal)continue;
                list.push({
                    idx,i,count,vertical,
                    coord:vertical?p.x:p.y,
                    lo:vertical?Math.min(p.y,n.y):Math.min(p.x,n.x),
                    hi:vertical?Math.max(p.y,n.y):Math.max(p.x,n.x)
                });
            }
        });
        return list;
    }
    /* Двигать можно только средние отрезки: у них оба соседа перпендикулярны. */
    function laneMovable81(seg){return seg.i>=1&&seg.i<=seg.count-2;}
    function laneShiftOk81(item,index,vertical,offset){
        const pts=item.pts;
        const p=pts[index],n=pts[index+1];
        const dx=vertical?offset:0, dy=vertical?0:offset;
        const boxes=Array.isArray(item.boxes)?item.boxes:[];
        const own=Array.isArray(item.own)?item.own:[];
        /* Соседние отрезки проверяем без «своих» карточек: первый отрезок
           начинается у порта варианта ответа ВНУТРИ карточки-источника и
           последний стоит в зазоре наконечника у карточки-приёмника — они
           касаются этих карточек по определению и не должны блокировать сдвиг. */
        const sideBoxes=own.length?boxes.filter(box=>!own.includes(box)):boxes;
        const movedA={x:p.x+dx,y:p.y+dy}, movedB={x:n.x+dx,y:n.y+dy};
        if(segBlocked81(movedA,movedB,boxes,6))return false;
        if(index>0&&segBlocked81(pts[index-1],movedA,sideBoxes,6))return false;
        if(index+2<pts.length&&segBlocked81(movedB,pts[index+2],sideBoxes,6))return false;
        const stage=document.getElementById('canvasStage');
        const maxX=(stage?.scrollWidth||3000)-4, maxY=(stage?.scrollHeight||1800)-4;
        for(const point of [movedA,movedB]){
            if(point.x<4||point.y<4||point.x>maxX||point.y>maxY)return false;
        }
        return true;
    }
    function laneApplyShift81(item,index,vertical,offset){
        const pts=item.pts;
        if(vertical){pts[index].x+=offset;pts[index+1].x+=offset;}
        else{pts[index].y+=offset;pts[index+1].y+=offset;}
        /* v276: запоминаем сдвинутые углы — у них pathSmooth81 ограничивает
           радиус, иначе кривые соседних дорожек пересекались у поворота. */
        if(!item.laneCorners)item.laneCorners=new Set();
        [pts[index],pts[index+1]].forEach(p=>{if(p)item.laneCorners.add(p.x.toFixed(1)+','+p.y.toFixed(1))});
    }
    function resolveLanes81(items){
        if(!Array.isArray(items)||items.length<2)return 0;
        let total=0;
        for(let pass=0;pass<2;pass++){
            const segments=laneSegments81(items);
            const taken=new Set();
            let moved=0;
            for(let i=0;i<segments.length;i++){
                if(taken.has(i))continue;
                const base=segments[i];
                const group=[i];
                for(let j=i+1;j<segments.length;j++){
                    if(taken.has(j))continue;
                    const other=segments[j];
                    if(other.vertical!==base.vertical)continue;
                    if(Math.abs(other.coord-base.coord)>LANE_TOLERANCE)continue;
                    if(Math.min(base.hi,other.hi)-Math.max(base.lo,other.lo)<LANE_MIN_OVERLAP)continue;
                    group.push(j);
                    taken.add(j);
                }
                taken.add(i);
                if(group.length<2)continue;
                const perItem=new Map();
                group.forEach(k=>{const seg=segments[k];if(!perItem.has(seg.idx))perItem.set(seg.idx,seg)});
                if(perItem.size<2)continue;
                const order=[...perItem.keys()].sort((x,y)=>x-y);
                order.slice(1).forEach((itemIndex,lane)=>{
                    const seg=perItem.get(itemIndex);
                    if(!laneMovable81(seg))return;
                    const offset=LANE_OFFSETS[lane%LANE_OFFSETS.length];
                    if(!laneShiftOk81(items[itemIndex],seg.i,seg.vertical,offset))return;
                    laneApplyShift81(items[itemIndex],seg.i,seg.vertical,offset);
                    moved++;
                });
            }
            total+=moved;
            if(!moved)break;
        }
        return total;
    }
    /* Пакетный маршрут: все связи разом, затем разведение по дорожкам.
       Возвращает массив d-строк в порядке запросов (null — ребро не построено). */
    function routeBatch81(reqs){
        const list=Array.isArray(reqs)?reqs:[];
        const cardBoxes=boxes81([]);
        const items=list.map(req=>{
            try{
                if(!req||!req.a||!req.b)return null;
                const built=buildRoute81(req.a,req.b,req.sourceId??null,req.targetId??null,req.sourceSectionId??null,req.targetSectionId??null,{cardBoxes});
                return built?{pts:built.pts,boxes:built.boxes,own:built.own}:null;
            }catch(routeError){
                if(window.console&&console.warn)console.warn('Маршрут связи не построен',routeError);
                return null;
            }
        });
        try{resolveLanes81(items);}catch(laneError){
            if(window.console&&console.warn)console.warn('Дорожки связей не разведены',laneError);
        }
        return items.map(item=>{
            if(!item)return null;
            try{return pathSmooth81(item.pts,item.boxes,item.laneCorners);}catch(smoothError){return null}
        });
    }
    window.__hdRouteBatchV264=routeBatch81;
    window.__hdResolveLanesV264=resolveLanes81;

    function effectiveEdges81(rs){
        const explicit=rs.filter(r=>!r.generatedSectionSequence).map(r=>[N81(r.from),N81(r.to)]).filter(e=>e[0]&&e[1]);
        const outBy=new Map();rs.filter(r=>!r.generatedSectionSequence&&r.kind!=='condition').forEach(r=>{
            const a=N81(r.from);if(!a)return;if(!outBy.has(a))outBy.set(a,[]);outBy.get(a).push(r);
        });
        const edges=[...explicit];
        for(const s of sections){
            // Тот же порядок, что и в реальном прохождении: массив `questions`, а не
            // координаты на холсте (см. effectiveEdges ниже).
            const qs=questions.filter(q=>N81(q.sectionId)===N81(s.id));
            for(let i=0;i<qs.length-1;i++){
                if(!(outBy.get(N81(qs[i].id))||[]).length)edges.push([N81(qs[i].id),N81(qs[i+1].id)]);
            }
        }
        return edges;
    }
    function hasPath81(start,target,rs){
        start=N81(start);target=N81(target);if(start===target)return true;
        const adj=new Map();for(const [a,b] of effectiveEdges81(rs)){if(!adj.has(a))adj.set(a,[]);adj.get(a).push(b)}
        const seen=new Set([start]),q=[start];while(q.length){const a=q.shift();for(const b of adj.get(a)||[]){if(b===target)return true;if(!seen.has(b)){seen.add(b);q.push(b)}}}return false;
    }
    function cloneWithoutOutgoing81(rs,ids){const set=new Set(ids.map(N81));return rs.filter(r=>{const f=questions.find(q=>N81(q.id)===N81(r.from));return !f||!set.has(N81(f.sectionId))});}
    function sectionQuestions81(sid){return questions.filter(q=>N81(q.sectionId)===N81(sid)).sort((a,b)=>N81(a.y)-N81(b.y)||N81(a.x)-N81(b.x));}

    function connectSections81(fromSid,toSid){
        fromSid=N81(fromSid);toSid=N81(toSid);
        if(!fromSid||!toSid||fromSid===toSid){showToast('Нельзя соединить раздел с самим собой');return false}
        const a=sectionQuestions81(fromSid),b=sectionQuestions81(toSid);
        if(!a.length||!b.length){showToast('Для соединения разделов в каждом разделе должен быть хотя бы один вопрос');return false}
        // Do not rebuild or alter the source section. Only replace the target
        // section's outgoing routes and create one section-to-section bridge.
        const targetIds=new Set(b.map(q=>N81(q.id)));
        const cleaned=rules.filter(r=>{
            if(r.generatedSectionSequence)return true;
            const fq=questions.find(q=>N81(q.id)===N81(r.from));
            return !fq || !targetIds.has(N81(fq.id));
        });
        const group='sg_'+Date.now().toString(36)+'_'+Math.random().toString(36).slice(2,9);
        const edges=[{from:N81(a[a.length-1].id),to:N81(b[0].id),sectionGroupId:group,sectionSourceId:fromSid,sectionTargetId:toSid}];
        for(let i=0;i<b.length-1;i++)edges.push({from:N81(b[i].id),to:N81(b[i+1].id),sectionGroupId:group,sectionTargetId:toSid});
        const candidate=cleaned.slice();
        edges.forEach(e=>candidate.push({from:e.from,to:e.to,isFromTop:true,kind:'normal'}));
        for(const e of edges){if(hasPath81(e.to,e.from,candidate)){notifyCycle();return false}}
        rules=cleaned;
        b.forEach(q=>{if(q.conditionLogic)q.conditionLogic=null});
        edges.forEach(e=>rules.push({id:nextRId++,from:e.from,to:e.to,answer:'',optionIndex:null,isFromTop:true,kind:'normal',sectionGroupId:group,sectionSourceId:e.sectionSourceId||null,sectionTargetId:e.sectionTargetId||null}));
        render();showToast('Разделы соединены');return true;
    }
    window.hdConnectSections81=connectSections81;

    // The legacy mouse controller still calls this global function when the user
    // finishes on a section input. Route section→section through the deterministic
    // block operation above instead of the old per-question implementation.
    window.connectFromTempV23=function(toQuestionId=null,toSectionId=null){
        if(!tempConnection)return;
        const tc=tempConnection;
        if(tc.isSectionSource && toSectionId){
            connectSections81(tc.fromSectionId,toSectionId);
            return;
        }
        let sourceId=tc.fromId?N81(tc.fromId):null;
        if(tc.isSectionSource){const qs=sectionQuestions81(tc.fromSectionId);sourceId=qs[qs.length-1]?.id||null}
        if(!sourceId){showToast('В источнике нет вопроса для соединения');return}
        if(toQuestionId){
            if(N81(toQuestionId)===N81(sourceId)){showToast('Нельзя соединить элемент с самим собой');return}
            if(typeof addRoute==='function'){
                addRoute({from:sourceId,to:N81(toQuestionId),isTop:!!tc.isFromTop&&!tc.isSectionSource,answer:tc.answer||'',optionIndex:tc.isSectionSource?null:tc.optionIndex,sectionSourceId:tc.isSectionSource?N81(tc.fromSectionId):null});
            }else if(typeof setRule==='function'){
                setRule(sourceId,tc.answer||'',!!tc.isFromTop&&!tc.isSectionSource,N81(toQuestionId),tc.isSectionSource?null:tc.optionIndex);
            }
            render();return;
        }
        if(toSectionId){
            if(typeof connectQuestionToSectionV61==='function'){
                connectQuestionToSectionV61(sourceId,tc.answer||'',!!tc.isFromTop&&!tc.isSectionSource,tc.isSectionSource?null:tc.optionIndex,N81(toSectionId),tc.isSectionSource?N81(tc.fromSectionId):null);
            }
            render();
        }
    };
    connectFromTempV23=window.connectFromTempV23;

    // Replace the old SVG renderer so target points and obstacle routing are determined
    // here and cannot be overwritten by historical getInPort/getTopPort wrappers.
    window.renderSvg=function(){
        const svg=document.getElementById('svgLayer'),stage=document.getElementById('canvasStage');if(!svg||!stage)return;
        const wr=stage.getBoundingClientRect();
        let html='<defs><marker id="hdArrowV81" viewBox="0 0 12 12" refX="10.3" refY="6" markerWidth="9" markerHeight="9" orient="auto"><path d="M1 1 L10.5 6 L1 11 L2.7 6 Z" fill="#466957"/></marker></defs>';
        rules.filter(r=>!r.generatedSectionSequence).forEach(r=>{
            const from=questions.find(q=>N81(q.id)===N81(r.from)),to=questions.find(q=>N81(q.id)===N81(r.to));if(!from||!to)return;
            let a=null,b=null;
            if(r.sectionSourceId)a=rectPoint81(secEl81(r.sectionSourceId),wr,'right');else a=r.isFromTop?questionRight81(from,wr):optionPoint81(from,r.optionIndex,r.answer,wr);
            if(r.sectionTargetId){
                const sec=secEl81(r.sectionTargetId);b=rectPoint81(sec,wr,'left');
            }else b=questionEnd81(to,wr);
            if(!a||!b)return;
            const path=r.sectionSourceId||r.sectionTargetId?routeSection81(a,b,r.sectionSourceId,r.sectionTargetId):routed81(a,b,from.id,to.id,from.sectionId,to.sectionId);
            html+=`<path d="${path}" fill="none" stroke="transparent" stroke-width="28" stroke-linecap="round" class="rule-hit" onclick="deleteRule(${r.id})"/><path d="${path}" fill="none" stroke="#6F947F" stroke-width="3" stroke-linecap="round" marker-end="url(#hdArrowV81)" class="rule-path" pointer-events="none"/>`;
        });
        if(tempConnection){
            const from=tempConnection.fromId?questions.find(q=>N81(q.id)===N81(tempConnection.fromId)):null;
            let a=null;
            if(tempConnection.isSectionSource)a=rectPoint81(secEl81(tempConnection.fromSectionId),wr,'right');
            else if(from)a=tempConnection.isFromTop?questionRight81(from,wr):optionPoint81(from,tempConnection.optionIndex,tempConnection.answer,wr);
            if(a){
                const p={x:tempConnection.x,y:tempConnection.y};
                const hover=document.elementFromPoint(tempConnection.clientX||0,tempConnection.clientY||0);
                const hn=hover?.closest?.('.node');
                let end=p;
                if(hn){const q=questions.find(x=>N81(x.id)===N81(hn.dataset.id));if(q)end=questionEnd81(q,wr)}
                else {const hs=hover?.closest?.('.section-canvas-block');if(hs)end=rectPoint81(hs,wr,'left')}
                const path=tempConnection.isSectionSource?routeSection81(a,end,tempConnection.fromSectionId,null):routed81(a,end,from?.id||null,hn?.dataset.id||null,from?.sectionId||null,null);
                html+=`<path d="${path}" fill="none" stroke="#6F947F" stroke-width="3.2" stroke-dasharray="8 6" stroke-linecap="round" marker-end="url(#hdArrowV81)" opacity=".92"/>`;
            }
        }
        svg.innerHTML=html;
    };
    renderSvg=window.renderSvg;

    function routeSection81(a,b,sourceSectionId=null,targetSectionId=null){
        // Section frames are large containers; route outside them, then enter the
        // target at its left boundary. This keeps section links readable.
        // Source and target frames (and their titles) are not obstacles for their own link.
        const skip=[sourceSectionId,targetSectionId].filter(Boolean);
        const obs=[...blocks81(skip),...labelBoxes81(skip)];
        const route=routeManhattan81(a,b,obs);
        /* v258: карточки вопросов не участвуют в маршрутизации разделов (иначе
           связь между большими рамками уходила бы в длинный обход), но
           скругления углов не должны срезать в них. */
        const cardBoxes=boxes81([]);
        return route?pathSmooth81(route,cardBoxes):pathSmooth81([a,{x:b.x,y:a.y},b],cardBoxes);
    }
    window.__hdRoutingV81=true;
    window.__hdRoutePathV81=routed81;
    /* v258: зазор дохода стрелки до карточки. Финальный контроллер (v85,
       ниже в этом же файле) строит точку-приёмник сам, поэтому зазор отдаётся
       ему явно, чтобы острие наконечника не упиралось в границу карточки. */
    window.__hdCardGapV81=CARD_GAP;
    if(document.getElementById('builderScreen'))requestAnimationFrame(()=>render());
})();

/* v84 superseded: section input ports are retained by the final controller. */


/* ================= v85 — unified connection controller ================= */
(function(){
    const N=v=>Number(v)||0;
    const QW=285;
    let drag=null;
    let active=null;

    // Expose the robust routed path helpers from v81 without duplicating their
    // obstacle algorithm. The renderer itself remains untouched.
    const routePath=window.__hdRoutePathV81||null;

    function stagePoint(e){
        const r=getStageRect();
        return {x:(e.clientX-r.left)/zoom,y:(e.clientY-r.top)/zoom};
    }
    function nodeEl(id){return document.querySelector(`#canvasStage .node[data-id="${N(id)}"]`)}
    function sectionEl(id){return document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${N(id)}"]`)}
    function point(el,side){
        if(!el)return null;
        const r=el.getBoundingClientRect(),wr=getStageRect();
        if(side==='left')return{x:(r.left-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
        if(side==='right')return{x:(r.right-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
        return{x:(r.left+r.width/2-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
    }
    function optionPoint(q,index,answer){
        const n=nodeEl(q.id);if(!n)return null;
        const d=[...n.querySelectorAll('.port-dot')].find(x=>index!=null?N(x.dataset.optionIndex)===N(index):(x.dataset.answer||'')===(answer||''));
        return point(d,'center');
    }
    /* v270 — ТОЧКА ВЫХОДА СВЯЗИ ИЗ КАРТОЧКИ-ИСТОЧНИКА.
       Раньше старт ребра «от варианта ответа» брался из центра порта
       .port-dot, а порт стоит ВНУТРИ карточки (~25 px от правого края).
       Поэтому видимый «хвост» линии начинался внутри карточки и читался как
       лишний отрезок по её полю. Теперь:
         • x — ровно ПРАВАЯ граница карточки (.node getBoundingClientRect().right),
           то есть ни линия, ни наконечник не попадают внутрь своей карточки;
         • y — центр ТОЙ ЖЕ строки порта (.port-dot), чтобы стрелка не прыгала
           по высоте относительно порта и зазор у приёмника оставался 12 px.
       Общий выход (.node-connect-handle, isFromTop) уже выходит из правой
       границы по центру карточки — его поведение не меняется. */
    function optionExitPoint(q,index,answer){
        const n=nodeEl(q.id);if(!n)return null;
        const wr=getStageRect(),r=n.getBoundingClientRect();
        const d=[...n.querySelectorAll('.port-dot')].find(x=>index!=null?N(x.dataset.optionIndex)===N(index):(x.dataset.answer||'')===(answer||''));
        const dr=d?d.getBoundingClientRect():null;
        const cy=dr?(dr.top+dr.height/2-r.top):r.height/2;
        return {x:(r.right-wr.left)/zoom,y:(r.top+cy-wr.top)/zoom};
    }
    /* v258/v259: у стрелки две разные точки конца.
       questionTargetPoint() — конец ВИДИМОЙ линии: CARD_GAP px левее левой
       границы карточки, поэтому линия не заходит под карточку.
       questionTipPoint() — точка ОСТРИЯ наконечника: ровно левая граница
       карточки. Между ними рисуется невидимый «несущий» отрезок длиной
       ARROW_LEN (14 user units — ровно длина головки маркера), и marker-end
       висит именно на нём: головка целиком лежит в зазоре, острие касается
       карточки, а линия остаётся короткой. */
    const CARD_GAP=Number(window.__hdCardGapV81)||12;
    const ARROW_LEN=14;
    function questionTargetPoint(id){
        const p=point(nodeEl(id),'left');
        return p?{x:p.x-CARD_GAP,y:p.y}:null;
    }
    function questionTipPoint(id){
        const p=point(nodeEl(id),'left');
        return p?{x:p.x,y:p.y}:null;
    }
    function sourcePoint(c){
        if(c.mode==='section')return point(sectionEl(c.fromSectionId),'right');
        const q=questions.find(x=>N(x.id)===N(c.fromId));if(!q)return null;
        return c.mode==='option'?optionExitPoint(q,c.optionIndex,c.answer):point(nodeEl(q.id),'right');
    }
    function targetPoint(target){
        if(target.kind==='question')return questionTargetPoint(target.id);
        return point(sectionEl(target.id),'left');
    }

    function clearFeedback(){
        document.querySelectorAll('#canvasStage .connection-source-active,#canvasStage .connection-target-hover,#canvasStage .connection-target-section,#canvasStage .connection-target-invalid,#canvasStage .connection-option-active').forEach(el=>el.classList.remove('connection-source-active','connection-target-hover','connection-target-section','connection-target-invalid','connection-option-active'));
    }
    function markSource(){
        clearFeedback();if(!active)return;
        if(active.mode==='section')sectionEl(active.fromSectionId)?.classList.add('connection-source-active');
        else{nodeEl(active.fromId)?.classList.add('connection-source-active');if(active.mode==='option')optionPointEl(active)?.classList.add('connection-option-active');}
    }
    function optionPointEl(c){
        const n=nodeEl(c.fromId);return n?[...n.querySelectorAll('.port-dot')].find(d=>c.optionIndex!=null?N(d.dataset.optionIndex)===N(c.optionIndex):(d.dataset.answer||'')===(c.answer||'')):null;
    }

    function normalEdges(rs){return rs.filter(r=>!r.generatedSectionSequence&&r.kind!=='condition'&&N(r.from)&&N(r.to)).map(r=>[N(r.from),N(r.to)]);}
    function effectiveEdges(rs){
        const edges=normalEdges(rs),out=new Map();
        rs.filter(r=>!r.generatedSectionSequence&&r.kind!=='condition').forEach(r=>{const f=N(r.from);if(!out.has(f))out.set(f,[]);out.get(f).push(r)});
        sections.forEach(s=>{
            // Неявное продолжение внутри раздела идёт в том же порядке, что и реальный
            // проход опроса: разделы по порядку, вопросы — в порядке массива `questions`
            // (как в прохождении/предпросмотре). Раньше здесь стояла сортировка по
            // координатам холста (x, затем y): карточки расставлены свободно, поэтому
            // возникали фиктивные переходы (например 3 → 1) и валидные связи
            // отвергались как «зацикливание».
            const qs=questions.filter(q=>N(q.sectionId)===N(s.id));
            for(let i=0;i<qs.length-1;i++)if(!(out.get(N(qs[i].id))||[]).length)edges.push([N(qs[i].id),N(qs[i+1].id)]);
        });
        return edges;
    }
    function hasPath(from,to,rs){
        from=N(from);to=N(to);if(!from||!to)return false;if(from===to)return true;
        const adj=new Map();for(const [a,b] of effectiveEdges(rs)){if(!adj.has(a))adj.set(a,[]);adj.get(a).push(b)}
        const seen=new Set([from]),q=[from];while(q.length){const a=q.shift();for(const b of adj.get(a)||[]){if(b===to)return true;if(!seen.has(b)){seen.add(b);q.push(b)}}}return false;
    }
    function wouldCycle(from,to,candidate){return hasPath(to,from,candidate)}
    function groupClean(rs,removeIds){
        const ids=new Set(removeIds.map(N));const groups=new Set(rs.filter(r=>ids.has(N(r.id))&&r.sectionGroupId).map(r=>r.sectionGroupId));
        return rs.filter(r=>!ids.has(N(r.id))&&!groups.has(r.sectionGroupId));
    }
    function outgoing(from){return rules.filter(r=>N(r.from)===N(from)&&!r.generatedSectionSequence)}

    function commitQuestionRoute(c,toId){
        const from=N(c.fromId),to=N(toId);if(!from||!to||from===to){showToast('Нельзя соединить вопрос с самим собой');return false}
        const q=questions.find(x=>N(x.id)===from);if(!q)return false;
        if(c.mode==='option'){
            // Answer-specific routing is allowed even when the question currently has
            // a common output: the first answer connection converts the common output
            // into answer-specific routing. Conditional routing remains exclusive.
            if(outgoing(from).some(r=>r.kind==='condition')){showToast('У вопроса уже используется условная связь');return false}
            const old=outgoing(from).find(r=>!r.isFromTop&&(c.optionIndex!=null?N(r.optionIndex)===N(c.optionIndex):r.answer===c.answer));
            const common=outgoing(from).filter(r=>r.isFromTop);
            let candidate=groupClean(rules,[...common.map(r=>r.id),...(old?[old.id]:[])]);
            if(candidate.some(r=>N(r.from)===from&&!r.isFromTop&&!r.generatedSectionSequence&&N(r.optionIndex)===N(c.optionIndex)&&N(r.to)===to)){showToast('Такая связь уже существует');return false}
            candidate.push({from,to,isFromTop:false,optionIndex:c.optionIndex,kind:'normal'});
            if(wouldCycle(from,to,candidate)){notifyCycle();return false}
            rules=groupClean(rules,[...common.map(r=>r.id),...(old?[old.id]:[])]);
            rules.push({id:nextRId++,from,to,answer:c.answer||'',optionIndex:c.optionIndex==null?null:N(c.optionIndex),isFromTop:false,kind:'normal'});
            return true;
        }
        // Common source: replacing its outgoing routes happens only after validation.
        const old=outgoing(from);
        if(old.some(r=>r.isFromTop&&N(r.to)===to)){showToast('Такая связь уже существует');return false}
        const candidate=groupClean(rules,old.map(r=>r.id));
        candidate.push({from,to,isFromTop:true,kind:'normal'});
        if(wouldCycle(from,to,candidate)){notifyCycle();return false}
        rules=groupClean(rules,old.map(r=>r.id));
        q.conditionLogic=null;
        rules.push({id:nextRId++,from,to,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
        return true;
    }

    function clearSectionOutgoing(sids,rs){
        const ids=new Set(sids.map(N));
        const affected=rs.filter(r=>{const q=questions.find(x=>N(x.id)===N(r.from));return q&&ids.has(N(q.sectionId))});
        return groupClean(rs,affected.map(r=>r.id));
    }
    function sectionQs(sid){return questions.filter(q=>N(q.sectionId)===N(sid))}

    function commitSectionToSection(fromSid,toSid){
        fromSid=N(fromSid);toSid=N(toSid);
        if(!fromSid||!toSid||fromSid===toSid){showToast('Нельзя соединить раздел с самим собой');return false}
        const a=sectionQs(fromSid),b=sectionQs(toSid);
        if(!a.length||!b.length){showToast('В каждом разделе должен быть хотя бы один вопрос');return false}

        // IMPORTANT: connecting a section must not rewrite the source section.
        // Keep every existing rule in the source section intact. Only create the
        // explicit transition from the source section's last question to the
        // target section's first question, plus the target section's generated
        // sequential continuation.
        const sourceLast=N(a[a.length-1].id), targetFirst=N(b[0].id);
        const candidate=rules.slice();
        const transition={from:sourceLast,to:targetFirst,isFromTop:true,kind:'normal',sectionSourceId:fromSid,sectionTargetId:toSid};
        candidate.push(transition);
        for(let i=0;i<b.length-1;i++){
            candidate.push({from:N(b[i].id),to:N(b[i+1].id),isFromTop:true,kind:'normal',generatedSectionSequence:true,sectionGroupId:'pending'});
        }
        if(wouldCycle(sourceLast,targetFirst,candidate)){
            notifyCycle();
            return false;
        }

        const group='sg_'+Date.now().toString(36)+'_'+Math.random().toString(36).slice(2,8);
        rules.push({id:nextRId++,from:sourceLast,to:targetFirst,answer:'',optionIndex:null,isFromTop:true,kind:'normal',sectionGroupId:group,sectionSourceId:fromSid,sectionTargetId:toSid});
        for(let i=0;i<b.length-1;i++){
            rules.push({id:nextRId++,from:N(b[i].id),to:N(b[i+1].id),answer:'',optionIndex:null,isFromTop:true,kind:'normal',generatedSectionSequence:true,sectionGroupId:group});
        }
        return true;
    }

    function begin(c,e){
        if(active)finish({clientX:e.clientX,clientY:e.clientY,target:e.target,preventDefault(){},stopImmediatePropagation(){}});
        active={...c,...stagePoint(e),clientX:e.clientX,clientY:e.clientY};window.__hdConnection=active;window.__hdConnecting=true;
        markSource();document.addEventListener('mousemove',move,true);document.addEventListener('mouseup',finish,true);
        /* v277: автоскролл холста, пока связь тянется к краю. */
        connLastPoint={clientX:e.clientX,clientY:e.clientY};
        if(window.hdCanvasAutoScroll)window.hdCanvasAutoScroll.start(connLastPoint,connAutoScrollStep);
        e.preventDefault();e.stopImmediatePropagation();scheduleSvg();
    }
    /* v277 — автоскролл при протяжке связи.
       Канва (#canvasWrapper) — отдельный контейнер прокрутки, поэтому увести
       стрелку к карточке за нижней границей окна раньше было невозможно: холст
       стоял, а связь «упиралась» в край. Теперь при подходе курсора к любой
       границе холста (горячая зона 72 px) холст едет в эту сторону со скоростью,
       зависящей от расстояния до края, а связь пересчитывается от той же
       клиентской точки — стрелка следует за прокруткой. Цикл живёт в
       hdCanvasAutoScroll (rAF), останавливается вне горячей зоны и на отпускании. */
    let connLastPoint=null;
    function connAutoScrollStep(){
        if(!active||!connLastPoint)return;
        if(typeof hdDropStageRect==='function')hdDropStageRect();
        Object.assign(active,stagePoint(connLastPoint));
        movePoint={clientX:connLastPoint.clientX,clientY:connLastPoint.clientY};
        window.__hdConnection=active;
        applyMove();
    }
    window.__hdBeginConnectionV85=begin;
    /* v269 (производительность): при проведении связи кадр перерисовывается
       один раз. Раньше на каждое mousemove шли elementFromPoint (форсирует
       layout), querySelectorAll по всем подсветкам и пересчёт пути — при
       120 Гц и на слабой машине это несколько лишних раскладок в кадр.
       Координаты источника обновляются сразу (жест и hit-testing в mouseup
       видят актуальную точку), а подсветка цели и превью стрелки — в rAF. */
    let moveRaf=0;
    let movePoint=null;
    function applyMove(){
        moveRaf=0;
        if(!active||!movePoint)return;
        const target=hitTarget(movePoint);
        markTarget(target);
        window.__hdConnection=active;
        if(!updatePreviewPath())scheduleSvg();
    }
    function move(e){
        if(!active)return;Object.assign(active,stagePoint(e),{clientX:e.clientX,clientY:e.clientY});markSource();
        movePoint={clientX:e.clientX,clientY:e.clientY};
        connLastPoint={clientX:e.clientX,clientY:e.clientY};
        if(window.hdCanvasAutoScroll)window.hdCanvasAutoScroll.track(connLastPoint);
        if(!moveRaf){
            if(typeof requestAnimationFrame==='function')moveRaf=requestAnimationFrame(applyMove);
            else moveRaf=setTimeout(applyMove,16);
        }
        e.preventDefault();
    }
    function hitTarget(e){
        const el=document.elementFromPoint(e.clientX,e.clientY);
        const node=el?.closest?.('#canvasStage .node');
        if(node)return{kind:'question',id:N(node.dataset.id),el:node};
        const sec=el?.closest?.('#canvasStage .section-canvas-block');
        if(sec)return{kind:'section',id:N(sec.dataset.sectionId),el:sec};
        return null;
    }
    function valid(c,t){
        if(!t)return false;
        if(t.kind==='section'){
            const tq=sectionQs(t.id);
            if(!tq.length)return false;
            if(c.mode==='section')return N(t.id)!==N(c.fromSectionId);
            const first=tq[0].id;
            return routeCandidateValid(c,first);
        }
        return routeCandidateValid(c,N(t.id));
    }
    function routeCandidateValid(c,to){
        const from=c.mode==='section'?sectionQs(c.fromSectionId).slice(-1)[0]?.id:c.fromId;
        if(!from||!to||N(from)===N(to))return false;
        let candidate=rules.slice();
        if(c.mode==='section')return !wouldCycle(from,to,candidate);
        if(c.mode==='question'){
            const outgoingIds=outgoing(from).map(r=>r.id);
            candidate=groupClean(candidate,outgoingIds);
        }else{
            const same=outgoing(from).filter(r=>!r.isFromTop&&(c.optionIndex!=null?N(r.optionIndex)===N(c.optionIndex):r.answer===c.answer));
            candidate=groupClean(candidate,same.map(r=>r.id));
            // A common output may coexist temporarily with the answer gesture.
            // commitQuestionRoute() replaces that common route after validation.
            // Do not reject the first answer connection merely because a common
            // route already exists.
        }
        if(candidate.some(r=>N(r.from)===N(from)&&N(r.to)===N(to)&&r.kind!=='condition'&&!r.generatedSectionSequence&&((c.mode==='question'&&r.isFromTop)||(c.mode==='option'&&!r.isFromTop&&N(r.optionIndex)===N(c.optionIndex)))))return false;
        candidate.push({from:N(from),to:N(to),isFromTop:c.mode==='question',optionIndex:c.mode==='option'?c.optionIndex:null,kind:'normal'});
        return !wouldCycle(from,to,candidate);
    }
    function markTarget(t){
        document.querySelectorAll('#canvasStage .connection-target-hover,#canvasStage .connection-target-section,#canvasStage .connection-target-invalid').forEach(el=>el.classList.remove('connection-target-hover','connection-target-section','connection-target-invalid'));
        if(!t)return;
        t.el.classList.add(valid(active,t)?(t.kind==='question'?'connection-target-hover':'connection-target-section'):'connection-target-invalid');
    }
    function finish(e){
        if(!active)return;
        const c=active;active=null;window.__hdConnection=null;window.__hdConnecting=false;document.removeEventListener('mousemove',move,true);document.removeEventListener('mouseup',finish,true);
        /* v277: автоскролл гаснет вместе с жестом. */
        connLastPoint=null;
        if(window.hdCanvasAutoScroll)window.hdCanvasAutoScroll.stop();
        const t=hitTarget(e);let ok=false;
        try{
            if(t&&valid(c,t)){
                if(c.mode==='section'&&t.kind==='section')ok=commitSectionToSection(c.fromSectionId,t.id);
                else if(t.kind==='question')ok=commitQuestionRoute(c,t.id);
                else{const first=sectionQs(t.id)[0];ok=first?commitQuestionRoute({...c,mode:c.mode==='question'?'question':c.mode},first.id):false;}
                if(ok)showToast('Связь добавлена');
            }else if(t)showToast('Связь недоступна: дубликат, зацикливание или несовместимый выход');
        }finally{clearFeedback();render()}
        e.preventDefault();e.stopImmediatePropagation();
    }

    function bind(){
        const stage=document.getElementById('canvasStage');if(!stage)return;
        stage.addEventListener('mousedown',function(e){
            const port=e.target.closest?.('.port-dot');
            if(port){
                if(port.classList.contains('disabled')){showToast('Выход по варианту недоступен');return}
                begin({mode:'option',fromId:N(port.dataset.id),answer:port.dataset.answer||'',optionIndex:port.dataset.optionIndex===''?null:N(port.dataset.optionIndex)},e);return;
            }
            const handle=e.target.closest?.('.node-connect-handle');
            if(handle){begin({mode:'question',fromId:N(handle.closest('.node').dataset.id),answer:'',optionIndex:null},e);return}
            const sectionPort=e.target.closest?.('.section-connect-port');
            if(sectionPort&&!sectionPort.classList.contains('disabled')){begin({mode:'section',fromSectionId:N(sectionPort.dataset.sectionId)},e);return}
            const node=e.target.closest?.('.node');
            if(node){
                const id=N(node.dataset.id);
                selectedQuestionId=id;
                selectedSectionId=N(questions.find(q=>N(q.id)===id)?.sectionId);
                document.querySelectorAll('#canvasStage .node.selected').forEach(n=>n.classList.remove('selected'));
                node.classList.add('selected');
                document.querySelectorAll('#canvasStage .section-canvas-block.selected-section').forEach(s=>s.classList.remove('selected-section'));
                renderList();
                renderPanel();
            }
        },true);
    }

    // v81's obstacle router is local; expose it once for this controller.
    // The renderer remains controlled by v81 below, but section input ports are gone.
    const prior=window.renderSvg;
    const SVG_NS='http://www.w3.org/2000/svg';
    const ruleElements=new Map(); // rule id -> {hit, path, tip, d, tipD}
    let previewEl=null;
    /* v259: несущий отрезок наконечника у тянущейся связи (см. setPreview). */
    let previewTipEl=null;
    /* v236: наконечник стрелки.
       Раньше маркер создавался ТОЛЬКО если в <svg> не было <defs>. Любой
       посторонний рендерер (легаси-редакции renderSvg в этом же проекте пишут
       svg.innerHTML='<defs><marker id="arrow">…'), а также импорт/сброс слоя
       оставляли <defs> без #hdArrowUnified, и все url(#hdArrowUnified)
       превращались в «линию без наконечника». Теперь маркер проверяется и
       восстанавливается на каждой перерисовке.

       markerUnits="userSpaceOnUse" фиксирует размер головки в координатах
       холста (не зависит от stroke-width), поэтому наконечник одинаков на
       масштабах 40 %, 67 % и 160 % — вместе с линией его масштабирует CSS
       transform #canvasStage. refX=15 при viewBox 0 0 16 16 и острие в x=15
       совпадает с концом линии, поэтому острие ровно касается края карточки, а
       сама головка (14 user units) остаётся снаружи, над линией, и не прячется
       под карточкой. overflow="visible" — страховка от обрезки маркера по
       viewport. */
    const ARROW_MARKER_ID='hdArrowUnified';
    const ARROW_HEAD_D='M1 1 L15 8 L1 15 L4.4 8 Z';
    function ensureArrowMarker(svg){
        let marker=svg.querySelector('#'+ARROW_MARKER_ID);
        if(marker)return marker;
        let defs=svg.querySelector('defs');
        if(!defs){
            defs=document.createElementNS(SVG_NS,'defs');
            svg.insertBefore(defs,svg.firstChild);
        }
        marker=document.createElementNS(SVG_NS,'marker');
        marker.id=ARROW_MARKER_ID;
        marker.setAttribute('viewBox','0 0 16 16');
        marker.setAttribute('refX','15');
        marker.setAttribute('refY','8');
        marker.setAttribute('markerWidth','16');
        marker.setAttribute('markerHeight','16');
        marker.setAttribute('markerUnits','userSpaceOnUse');
        marker.setAttribute('orient','auto');
        marker.setAttribute('overflow','visible');
        const head=document.createElementNS(SVG_NS,'path');
        head.setAttribute('d',ARROW_HEAD_D);
        head.setAttribute('fill','#466957');
        head.setAttribute('overflow','visible');
        marker.appendChild(head);
        defs.appendChild(marker);
        return marker;
    }
    function ensureMarker(){
        const svg=document.getElementById('svgLayer');if(!svg)return null;
        // Маркер не должен обрезаться ни самим SVG, ни его контейнером.
        if(svg.getAttribute('overflow')!=='visible')svg.setAttribute('overflow','visible');
        if(svg.style.overflow!=='visible')svg.style.overflow='visible';
        ensureArrowMarker(svg);
        return svg;
    }
    window.hdEnsureArrowMarker=()=>{const svg=ensureMarker();return !!svg;};
    function ruleElementPair(svg,ruleId){
        const hit=document.createElementNS(SVG_NS,'path');
        hit.setAttribute('fill','none');
        hit.setAttribute('stroke','transparent');
        hit.setAttribute('stroke-width','30');
        hit.setAttribute('stroke-linecap','round');
        // v236: классы нужны CSS-правилам #svgLayer .rule-hit/.rule-path,
        // без них клики по связи и pointer-events настраивались только инлайном.
        hit.setAttribute('class','rule-hit');
        hit.dataset.ruleId=String(ruleId);
        hit.addEventListener('click',()=>{
            const id=Number(hit.dataset.ruleId);
            if(typeof window.deleteRule==='function')window.deleteRule(id);
        });
        const path=document.createElementNS(SVG_NS,'path');
        path.setAttribute('fill','none');
        path.setAttribute('stroke','#6F947F');
        path.setAttribute('stroke-width','3');
        path.setAttribute('stroke-linecap','round');
        path.setAttribute('class','rule-path');
        path.setAttribute('marker-end','url(#'+ARROW_MARKER_ID+')');
        path.setAttribute('pointer-events','none');
        path.dataset.ruleId=String(ruleId);
        /* v259: несущий отрезок наконечника. Он прозрачный (stroke
           transparent) и потому невидим, но marker-end рисуется независимо от
           краски пути: головка стоит на этом отрезке, а не на конце линии.
           Длина отрезка равна длине головки (ARROW_LEN), поэтому острие
           приходится ровно на левую границу карточки-приёмника. */
        const tip=document.createElementNS(SVG_NS,'path');
        tip.setAttribute('fill','none');
        tip.setAttribute('stroke','transparent');
        tip.setAttribute('stroke-width','1');
        tip.setAttribute('class','rule-tip');
        tip.setAttribute('marker-end','url(#'+ARROW_MARKER_ID+')');
        tip.setAttribute('pointer-events','none');
        tip.dataset.ruleId=String(ruleId);
        svg.appendChild(hit);
        svg.appendChild(path);
        svg.appendChild(tip);
        return {hit,path,tip,d:null,tipD:undefined};
    }
    /* v259: две точки конца одной стрелки. path рисует линию до зазора
       (questionTargetPoint), tip — невидимый отрезок от конца линии до левой
       границы карточки, на котором висит наконечник (questionTipPoint).
       Если острия нет (цель — раздел), маркер возвращается на саму линию. */
    function applyRuleEnds(entry,d,tipD){
        if(entry.d!==d){
            entry.hit.setAttribute('d',d);
            entry.path.setAttribute('d',d);
            entry.d=d;
        }
        const tip=tipD||'';
        if(entry.tipD!==tip){
            if(tip){
                entry.tip.setAttribute('d',tip);
                entry.path.removeAttribute('marker-end');
            }else{
                entry.tip.removeAttribute('d');
                entry.path.setAttribute('marker-end','url(#'+ARROW_MARKER_ID+')');
            }
            entry.tipD=tip;
        }
    }
    function setPreview(d,tipD){
        const svg=document.getElementById('svgLayer');
        if(!svg)return;
        if(!d){
            if(previewEl){previewEl.remove();previewEl=null}
            if(previewTipEl){previewTipEl.remove();previewTipEl=null}
            return;
        }
        if(!previewEl){
            previewEl=document.createElementNS(SVG_NS,'path');
            previewEl.id='hdPreviewPath';
            previewEl.setAttribute('fill','none');
            previewEl.setAttribute('stroke','#6F947F');
            previewEl.setAttribute('stroke-width','3.2');
            previewEl.setAttribute('stroke-dasharray','8 6');
            previewEl.setAttribute('stroke-linecap','round');
            previewEl.setAttribute('marker-end','url(#hdArrowUnified)');
            previewEl.setAttribute('opacity','.92');
            svg.appendChild(previewEl);
        }
        if(previewEl.getAttribute('d')!==d)previewEl.setAttribute('d',d);
        const tip=tipD||'';
        if(tip){
            if(!previewTipEl){
                previewTipEl=document.createElementNS(SVG_NS,'path');
                previewTipEl.id='hdPreviewTipPath';
                previewTipEl.setAttribute('fill','none');
                previewTipEl.setAttribute('stroke','transparent');
                previewTipEl.setAttribute('stroke-width','1');
                previewTipEl.setAttribute('marker-end','url(#hdArrowUnified)');
                previewTipEl.setAttribute('pointer-events','none');
            }
            if(previewTipEl.parentNode!==svg)svg.appendChild(previewTipEl);
            if(previewTipEl.getAttribute('d')!==tip)previewTipEl.setAttribute('d',tip);
            if(previewEl.hasAttribute('marker-end'))previewEl.removeAttribute('marker-end');
        }else{
            if(previewTipEl){previewTipEl.remove();previewTipEl=null}
            if(!previewEl.hasAttribute('marker-end'))previewEl.setAttribute('marker-end','url(#hdArrowUnified)');
        }
    }
    function geometrySignature(stage){
        const parts=[];
        // v236: масштаб входит в подпись, иначе смена zoom могла «съесть»
        // перерисовку при почти совпавших координатах (округление до пикселя).
        parts.push('z'+zoom);
        rules.forEach(r=>parts.push(`${r.id}:${r.from}:${r.to}:${r.optionIndex}:${r.isFromTop?'1':'0'}:${r.sectionSourceId||''}:${r.sectionTargetId||''}`));
        stage.querySelectorAll('.node').forEach(el=>{
            parts.push(`${el.dataset.id}@${el.offsetLeft},${el.offsetTop},${el.offsetWidth},${el.offsetHeight}`);
        });
        stage.querySelectorAll('.section-canvas-block').forEach(el=>{
            parts.push(`${el.dataset.sectionId}#${el.offsetLeft},${el.offsetTop},${el.offsetWidth},${el.offsetHeight}`);
        });
        stage.querySelectorAll('.section-canvas-label').forEach(el=>{
            parts.push(`L${el.offsetLeft},${el.offsetTop},${el.offsetWidth},${el.offsetHeight}`);
        });
        return parts.join('|');
    }
    let lastGeometrySignature=null;
    // v236: одна точка перерисовки слоя связей + защита от «залипших» элементов.
    function connectionsHealthy(svg){
        if(!svg.querySelector('#'+ARROW_MARKER_ID))return false;
        for(const entry of ruleElements.values()){
            if(entry.path.parentNode!==svg||entry.hit.parentNode!==svg)return false;
            /* v259: несущий отрезок наконечника живёт вместе со связью; если он
               потерялся (слой пересоздали), связь считается нездоровой и
               перерисовывается — иначе стрелка осталась бы без головки. */
            if(entry.tip&&entry.tip.parentNode!==svg)return false;
        }
        return true;
    }
    function renderUnifiedSvg(){
        const stage=document.getElementById('canvasStage');if(!stage)return;
        const svg=ensureMarker();if(!svg)return;
        // Nothing moved and the rule list is the same: the existing paths are still valid.
        // Элементы должны реально лежать в SVG: если слой пересоздали (или маркер
        // потерялся), подпись не имеет значения — рисуем заново.
        const signature=geometrySignature(stage);
        const sameRules=ruleElements.size===rules.length;
        if(!active&&signature===lastGeometrySignature&&sameRules&&connectionsHealthy(svg)){
            if(previewEl)setPreview('');
            return;
        }
        lastGeometrySignature=active?null:signature;
        const route=window.__hdRoutePathV81;
        const seen=new Set();
        const outPort=id=>document.querySelector(`#canvasStage .section-connect-port[data-section-id="${N(id)}"]`);
        const inPort=id=>document.querySelector(`#canvasStage .section-input-port[data-section-id="${N(id)}"]`);
        /* Render both explicit boundary rules and generated sequential links
           inside a section. Generated links are the visible continuation after
           entering a section, so hiding them makes the target section look
           disconnected even though the rules exist. */
        /* v264 — два прохода. Первый собирает концы всех связей, второй
           рисует. Между ними маршруты считаются ПАКЕТОМ
           (window.__hdRouteBatchV264): только видя все ломаные сразу, можно
           развести наложившиеся отрезки по дорожкам. Одна сломанная связь
           (битые координаты, удалённый раздел и т.п.) не должна гасить
           отрисовку остальных. */
        const plan=[];
        rules.forEach(r=>{
            try{
                const from=questions.find(q=>N(q.id)===N(r.from));if(!from)return;
                const to=questions.find(q=>N(q.id)===N(r.to));
                let a=null,b=null;
                // Section links attach to the port circles. The entry point is the circle's
                // left edge (not its center): the circle sits above the SVG, so a head drawn
                // at the center would be hidden behind it.
                if(r.sectionSourceId)a=point(outPort(r.sectionSourceId),'right')||point(sectionEl(r.sectionSourceId),'right');
                else if(r.isFromTop)a=point(nodeEl(from.id),'right');
                else a=optionExitPoint(from,r.optionIndex,r.answer);
                if(r.sectionTargetId)b=point(inPort(r.sectionTargetId),'left')||point(sectionEl(r.sectionTargetId),'left');
                else if(to)b=questionTargetPoint(to.id);
                if(!a||!b)return;
                if(!isFinite(a.x)||!isFinite(a.y)||!isFinite(b.x)||!isFinite(b.y))return;
                plan.push({rule:r,from,to,a,b});
            }catch(planError){
                if(window.console&&console.warn)console.warn('Связь пропущена',r,planError);
            }
        });
        let batch=null;
        if(plan.length>1&&typeof window.__hdRouteBatchV264==='function'){
            try{
                batch=window.__hdRouteBatchV264(plan.map(item=>({
                    a:item.a,b:item.b,
                    sourceId:item.from.id,
                    targetId:item.to?N(item.to.id):null,
                    sourceSectionId:item.from.sectionId,
                    targetSectionId:item.rule.sectionTargetId||null
                })));
            }catch(batchError){
                batch=null;
                if(window.console&&console.warn)console.warn('Пакетный маршрут не построен',batchError);
            }
        }
        plan.forEach((item,index)=>{
            const r=item.rule,from=item.from,to=item.to,a=item.a,b=item.b;
            try{
                const d=(batch&&batch[index])||(route?route(a,b,from.id,to?.id||null,from.sectionId,r.sectionTargetId||null):`M ${a.x} ${a.y} L ${b.x} ${b.y}`);
                if(!d||d.indexOf('NaN')>=0)return;
                /* v259: острие наконечника ставится на левую границу
                   карточки, линия кончается раньше (в зазоре CARD_GAP). */
                const tipPoint=(!r.sectionTargetId&&to)?questionTipPoint(to.id):null;
                const tipD=(tipPoint&&isFinite(tipPoint.x)&&isFinite(tipPoint.y))
                    ? `M ${(tipPoint.x-ARROW_LEN).toFixed(1)} ${tipPoint.y.toFixed(1)} L ${tipPoint.x.toFixed(1)} ${tipPoint.y.toFixed(1)}`
                    : '';
                const key=String(r.id);
                seen.add(key);
                let entry=ruleElements.get(key);
                // Элемент мог остаться от предыдущего слоя (svg пересоздан) —
                // тогда он detached и на экране его нет: пересоздаём.
                if(entry&&(entry.path.parentNode!==svg||entry.hit.parentNode!==svg||(entry.tip&&entry.tip.parentNode!==svg))){
                    try{entry.hit.remove();entry.path.remove();entry.tip?.remove();}catch (removeError) { console.warn('[hd] подавленное исключение', removeError); }
                    ruleElements.delete(key);
                    entry=null;
                }
                if(!entry){
                    entry=ruleElementPair(svg,r.id);
                    ruleElements.set(key,entry);
                }
                // Only the geometry changes while cards move: reuse the elements,
                // so the SVG is not rebuilt from scratch on every frame.
                applyRuleEnds(entry,d,tipD);
            }catch(ruleError){
                if(window.console&&console.warn)console.warn('Связь не нарисована',r,ruleError);
            }
        });
        for(const [key,entry] of [...ruleElements]){
            if(!seen.has(key)){
                entry.hit.remove();
                entry.path.remove();
                entry.tip?.remove();
                ruleElements.delete(key);
            }
        }
        if(!active){
            // Чужие прямые потомки <svg> (наследие легаси-рендереров, писавших
            // svg.innerHTML) иначе висят поверх настоящих связей и дают «двойные»
            // или «застывшие» стрелки.
            const owned=new Set();
            ruleElements.forEach(entry=>{owned.add(entry.hit);owned.add(entry.path);if(entry.tip)owned.add(entry.tip);});
            if(previewEl)owned.add(previewEl);
            if(previewTipEl)owned.add(previewTipEl);
            [...svg.children].forEach(child=>{
                if(child.tagName==='defs')return;
                if(!owned.has(child))child.remove();
            });
        }
        if(active){
            const d=activePathD();
            setPreview(d,activeTipD());
        }else{
            setPreview('','');
        }
    }
    // Принудительная перерисовка: сбрасывает подпись геометрии и перестраивает
    // слой (нужна наблюдателю за DOM, resize и восстановлению после импорта).
    function forceConnectionsRedraw(){
        lastGeometrySignature=null;
        try{renderUnifiedSvg();}catch(error){if(window.console&&console.warn)console.warn('Слой связей не перерисован',error);}
    }
    window.hdRenderConnections=renderUnifiedSvg;
    window.hdForceConnectionsRedraw=forceConnectionsRedraw;
    // Path of the link being dragged out right now.
    function activePathD(){
        if(!active)return '';
        try{
            const a=sourcePoint(active);
            if(!a)return '';
            const route=window.__hdRoutePathV81||null;
            let end={x:active.x,y:active.y};
            const t=hitTarget({clientX:active.clientX,clientY:active.clientY});
            if(t)end=targetPoint(t)||end;
            const from=active.fromId?questions.find(q=>N(q.id)===N(active.fromId)):null;
            if(route&&from)return route(a,end,from.id,t?.kind==='question'?t.id:null,from.sectionId,t?.kind==='section'?t.id:null);
            return `M ${a.x} ${a.y} L ${end.x} ${end.y}`;
        }catch(e){return ''}
    }
    /* v259: несущий отрезок наконечника у тянущейся связи — та же логика, что
       в renderUnifiedSvg: линия (activePathD) кончается в зазоре CARD_GAP, а
       острие стоит на левой границе карточки под курсором. */
    function activeTipD(){
        if(!active)return '';
        try{
            const t=hitTarget({clientX:active.clientX,clientY:active.clientY});
            if(!t||t.kind!=='question')return '';
            const tip=questionTipPoint(t.id);
            if(!tip||!isFinite(tip.x)||!isFinite(tip.y))return '';
            return `M ${(tip.x-ARROW_LEN).toFixed(1)} ${tip.y.toFixed(1)} L ${tip.x.toFixed(1)} ${tip.y.toFixed(1)}`;
        }catch(e){return ''}
    }
    // While dragging only the preview path is touched, so the committed links are not rebuilt.
    function updatePreviewPath(){
        const d=activePathD();
        if(!d)return false;
        setPreview(d,activeTipD());
        return true;
    }
    window.__hdRefreshPreview=updatePreviewPath;
    window.renderSvg=renderUnifiedSvg; renderSvg=renderUnifiedSvg;

    function wrapRenderNodes(){
        const prev=window.renderNodes;if(typeof prev!=='function')return;
        window.renderNodes=function(){
            prev();
            document.querySelectorAll('#canvasStage .node').forEach(n=>{
                // Bind once per element. Cloning on every render destroyed the node
                // identity and made the whole graph visibly rebuild on each edit.
                if(n.dataset.hdDragBound==='1')return;
                n.dataset.hdDragBound='1';
                n.addEventListener('mousedown',e=>{
                    if(e.target.closest('.port-dot,.node-connect-handle'))return;
                    const id=N(n.dataset.id),q=questions.find(x=>N(x.id)===id);if(!q)return;
                    selectedQuestionId=id;selectedSectionId=N(q.sectionId);
                    startDragNode(e);
                });
            });
        };
        renderNodes=window.renderNodes;
    }
    const stageClick=document.getElementById('canvasStage');
    if(stageClick){
        stageClick.addEventListener('click',e=>{
            const node=e.target.closest?.('.node');
            if(!node || e.target.closest('.port-dot,.node-connect-handle,.node-connect-zone'))return;
            const id=N(node.dataset.id);
            const q=questions.find(x=>N(x.id)===id);
            if(!q)return;
            selectedQuestionId=id;
            selectedSectionId=N(q.sectionId);
            stageClick.querySelectorAll('.node.selected').forEach(n=>n.classList.remove('selected'));
            node.classList.add('selected');
            renderList();
            renderPanel();
        });
    }
    bind();wrapRenderNodes();
    // v81 renderer will be used as-is; only its obsolete input ports are removed by the wrapper.
    // render() рассчитан на страницу конструктора: на остальных страницах
    // (#sectionList отсутствует) он падал с TypeError в консоли.
    requestAnimationFrame(()=>{if(document.getElementById('sectionList'))render()});
})();


/* ================= v236 — единый перерисовщик слоя связей ================= */
/* Причины «стрелки не появились» из аудита:
   1) перерисовка была привязана к отдельным вызовам renderSvg()/scheduleSvg();
      любой путь изменения (перетаскивание раздела своим обработчиком, импорт,
      отмена, перестановка карточек соседним модулем, ручной сдвиг рамки)
      мог изменить геометрию и не позвать отрисовку вовсе;
   2) ранний выход по «подписи геометрии» не проверял, что элементы связей
      всё ещё лежат в <svg> — после пересоздания слоя стрелки исчезали
      навсегда, хотя правила оставались;
   3) исключение в одной связи обрывало цикл отрисовки всех остальных.

   Здесь — одна точка входа hdScheduleConnectionsRedraw(): rAF-троттлинг,
   MutationObserver на #canvasStage (появление/удаление карточек и рамок,
   изменение их style), resize окна и scroll контейнера холста. Перерисовщик
   (renderUnifiedSvg выше) идемпотентен: если геометрия не менялась, он
   выходит сразу, поэтому лишние вызовы не стоят ничего. */
(function(){
    if(!document.getElementById('canvasStage'))return;

    let planned=false;
    let plannedForce=false;
    function redrawNow(){
        const force=plannedForce;
        planned=false;
        plannedForce=false;
        try{
            if(force){
                if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
                else if(typeof window.hdRenderConnections==='function')window.hdRenderConnections();
            }else if(typeof window.hdRenderConnections==='function'){
                // Обычный вызов: идемпотентный рендерер сам выйдет, если
                // геометрия и список связей не менялись.
                window.hdRenderConnections();
            }
        }catch(error){
            if(window.console&&console.warn)console.warn('Слой связей не перерисован',error);
        }
    }
    function hdScheduleConnectionsRedraw(force){
        if(force)plannedForce=true;
        if(planned)return;
        planned=true;
        if(typeof requestAnimationFrame==='function')requestAnimationFrame(redrawNow);
        else setTimeout(redrawNow,16);
    }
    window.hdScheduleConnectionsRedraw=hdScheduleConnectionsRedraw;

    const svg=document.getElementById('svgLayer');
    const isSvgOwned=node=>{
        if(!node)return false;
        const el=node.nodeType===1?node:node.parentNode;
        if(!el||!el.closest)return false;
        return el===svg||!!el.closest('#svgLayer');
    };
    const stage=document.getElementById('canvasStage');
    if(stage&&typeof MutationObserver==='function'){
        try{
            const observer=new MutationObserver(records=>{
                for(const record of records){
                    // Слой связей: собственная перерисовка не должна вызывать
                    // лавину, но если из <svg> что-то вычистили снаружи —
                    // восстанавливаем связи.
                    if(record.target===svg){
                        if(!record.removedNodes||!record.removedNodes.length)continue;
                        hdScheduleConnectionsRedraw(true);
                        return;
                    }
                    if(isSvgOwned(record.target))continue;
                    if(record.type==='attributes'){
                        const el=record.target;
                        if(!el.classList)continue;
                        if(!el.classList.contains('node')&&!el.classList.contains('section-canvas-block')&&!el.classList.contains('section-canvas-label'))continue;
                        if(record.attributeName!=='style')continue;
                    }
                    hdScheduleConnectionsRedraw();
                    return;
                }
            });
            observer.observe(stage,{childList:true,subtree:true,attributes:true,attributeFilter:['style','class']});
        }catch (error) { console.warn('[hd] подавленное исключение', error); }
    }

    const wrap=document.getElementById('canvasWrapper');
    if(wrap){
        // Геометрия связей живёт в координатах холста, поэтому прокрутка её не
        // меняет, но перерисовка после scroll закрывает случаи, когда контейнер
        // поменял размер (полноэкранный режим, панель справа) без resize окна.
        /* v247: Event из обработчика попадал в параметр force и каждая
           прокрутка запускала принудительную перерисовку ВСЕХ связей. Теперь
           обычный (идемпотентный) вызов: renderUnifiedSvg сам перерисовывает,
           только если изменилась геометрия или набор связей, поэтому стрелки
           после прокрутки/раскрытия панели всё равно остаются на месте. */
        wrap.addEventListener('scroll',()=>hdScheduleConnectionsRedraw(),{passive:true});
    }
    if(typeof window.addEventListener==='function'){
        /* resize/orientationchange — force=true явно: окно поменяло размер,
           геометрия пересчитывается независимо от подписи. */
        window.addEventListener('resize',()=>hdScheduleConnectionsRedraw(true));
        window.addEventListener('orientationchange',()=>hdScheduleConnectionsRedraw(true));
    }
    // После первой отрисовки страницы слой мог быть создан до применения zoom
    // и сохранённых координат карточек — гарантируем один пересчёт.
    if(typeof requestAnimationFrame==='function')requestAnimationFrame(redrawNow);
    if(typeof setTimeout==='function')setTimeout(redrawNow,120);
})();


/* ================= v236 — «Последовательно»: цепочка внутри раздела ================= */
/* Что было не так (пункт «соединяет не очень последовательно»):
   • порядок брался по координатам на холсте (y, затем x), а не по порядку
     вопросов в разделе, поэтому связи шли не 1→2→3, а «сверху вниз» —
     после перетаскивания карточки цепочка получалась произвольной;
   • последний вопрос раздела соединялся с первым вопросом следующего раздела,
     то есть кнопка «Последовательно» сама делала межраздельные переходы,
     хотя для них есть отдельный жест «выход раздела → вход раздела»;
   • rules=[] стирало ВСЕ правила, включая ветвления по ответам и условные
     переходы, которые кнопка не должна трогать;
   • fitCanvas() после перестройки прыгал масштабом на 100–125 %.

   Новая редакция:
   – порядок — как в левой панели: разделы по порядку, вопросы по порядку
     массива questions внутри раздела;
   – одна связь «общий выход → следующий вопрос» на каждый вопрос раздела,
     кроме последнего, без межраздельных связей;
   – вопросы с ветвлениями (выходы по вариантам, условные переходы) и с
     явным переходом «вопрос → раздел» пропускаются: их логика сохраняется;
   – повторное нажатие не создаёт дублей, порядок/направление пересчитываются
     из актуального списка вопросов (после удаления, импорта, перестановки);
   – ни раскладка, ни масштаб не меняются. */
(function(){
    const num=value=>Number(value)||0;
    function sectionQuestionOrder(sectionId){
        return questions.filter(q=>num(q.sectionId)===num(sectionId));
    }
    // Вопросы, у которых есть собственная логика выхода, кнопка не трогает:
    // ветвления по вариантам ответа, условные переходы и явные переходы
    // «вопрос → раздел» (sectionSourceId/sectionTargetId).
    function hasExplicitExit(questionId){
        const id=num(questionId);
        return rules.some(r=>num(r.from)===id&&(
            r.kind==='condition'||
            r.sectionTargetId!=null||
            r.sectionSourceId!=null||
            (!r.isFromTop&&!r.generatedSectionSequence)
        ));
    }
    // Пара «источник → следующий по порядку внутри раздела».
    function sequentialPairs(){
        const pairs=[];
        if(!Array.isArray(sections))return pairs;
        sections.forEach(section=>{
            const ordered=sectionQuestionOrder(section.id);
            for(let i=0;i<ordered.length-1;i++)pairs.push({from:num(ordered[i].id),to:num(ordered[i+1].id)});
        });
        return pairs;
    }
    function makeSequentialV236(){
        if(!Array.isArray(questions)||questions.length<2){showToast('Добавьте минимум два вопроса');return false}
        const pairs=sequentialPairs();
        if(!pairs.length){showToast('В каждом разделе нужен хотя бы один вопрос');return false}
        const removeIds=new Set();
        const newLinks=[];
        let skipped=0,already=0;
        pairs.forEach(pair=>{
            if(hasExplicitExit(pair.from)){skipped++;return}
            const outgoing=rules.filter(r=>num(r.from)===pair.from);
            const kept=outgoing.find(r=>r.isFromTop&&!r.generatedSectionSequence&&num(r.to)===pair.to);
            // Всё остальное исходящее этого вопроса — устаревший шаг цепочки или
            // дубль: заменяем единственной связью с правильным следующим вопросом.
            (kept?outgoing.filter(r=>r!==kept):outgoing).forEach(r=>removeIds.add(num(r.id)));
            if(kept)already++;
            else newLinks.push(pair);
        });
        if(!newLinks.length&&!removeIds.size){
            showToast('Цепочка уже построена');
            return true;
        }
        if(removeIds.size)rules=rules.filter(r=>!removeIds.has(num(r.id)));
        newLinks.forEach(pair=>{
            rules.push({id:nextRId++,from:pair.from,to:pair.to,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
        });
        render();
        // Перерисовка слоя связей — отдельно и всегда: render() мог быть
        // перехвачен соседними модулями.
        if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw();
        else if(typeof scheduleSvg==='function')scheduleSvg();
        const total=newLinks.length+already;
        const parts=[`Последовательная цепочка: ${total} ${total===1?'связь':'связи'}`];
        if(skipped)parts.push(`с собственной логикой выхода не тронуто: ${skipped}`);
        showToast(parts.join(', '));
        return true;
    }
    window.makeSequential=makeSequentialV236;
    // Обе глобальные записи (функция-объявление из app-builder-core.js и
    // последняя редакция app-auth-and-roles.js) перекрываются одной новой.
    try{makeSequential=makeSequentialV236;}catch (error) { console.warn('[hd] подавленное исключение', error); }
    window.hdSequentialPairs=sequentialPairs;
})();

