const unit = v => v.map(x => x / Math.hypot(...v));
const cross = ([a,b,c],[x,y,z]) => [b*z-c*y,c*x-a*z,a*y-b*x];

// Tube around a trefoil. The tangent and radial frame give smooth normals.
export function knot() {
  const center = t => [Math.sin(t)+2*Math.sin(2*t), Math.cos(t)-2*Math.cos(2*t), -Math.sin(3*t)];
  const vertex = (i,j) => {
    const t = i*Math.PI/120, angle = j*Math.PI/16;
    const p = center(t), next = center(t+0.0001);
    const tangent = unit(next.map((x,k) => x-p[k]));
    const side = unit(cross(tangent,[0,0,1])), up = cross(side,tangent);
    const n = side.map((x,k) => x*Math.cos(angle)+up[k]*Math.sin(angle));
    return [...p.map((x,k) => x+0.49*n[k]), i/240, j/32, ...n, 1,0.94,0.88,1];
  };
  const data = [];
  for (let i=0;i<240;i++) for (let j=0;j<32;j++) {
    const a=vertex(i,j), b=vertex(i+1,j), c=vertex(i+1,j+1), d=vertex(i,j+1);
    data.push(...a,...b,...c,...a,...c,...d);
  }
  return new Float32Array(data);
}

export const lighting = [0,0,0,3, 0.7,0.65,0.6,32, 0.06,0.08,0.14,1,
    1,1,1,0.15, 0,0,0,0, 0,0,0,0,
    1,0.97,0.94,1.65, -0.6,0.8,1,0, 1,0,0,0,
    0.5,0.78,1,6, 3,-2,-6,8, 2,0,0,0];

export function checkerPixel(x,y) {
  return (Math.floor(x/32)+Math.floor(y/32))%2 ? [255,155,78,255] : [58,181,202,255];
}
