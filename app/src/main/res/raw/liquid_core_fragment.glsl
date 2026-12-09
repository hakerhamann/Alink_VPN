precision mediump float;
varying mediump vec3 vWorld;
varying mediump vec3 vNormal;
varying mediump vec3 vMaterial;
varying mediump float vRipple;
uniform mediump vec4 uPose;

float strip(vec3 ray, vec3 center, vec3 direction, float width, float lengthScale) {
    vec3 basis=normalize(cross(center,direction));
    float across=dot(ray,basis);
    float along=(1.-dot(ray,center));
    return exp(-across*across*width - along*along*lengthScale);
}
vec3 studio(vec3 ray, float energy, float diffuse) {
    vec3 white=vec3(.72,.80,.99);
    vec3 warm=vec3(1.,.50,.24);
    vec3 blue=vec3(.23,.65,1.);
    float b=strip(ray,normalize(vec3(-.56,.82,.74)),vec3(.7,-.24,.0),60.,8.);
    float r=strip(ray,normalize(vec3(.75,-.30,.48)),vec3(.32,.87,.25),90.,19.);
    float t=strip(ray,normalize(vec3(.12,.75,-.61)),vec3(.90,.30,0.),160.,17.);
    return vec3(.045,.062,.094)+white*(b*1.25+t*.74)
       + warm*(r*.48 + b*.24*energy) + blue*(t*.68 + r*.45*energy)
       + diffuse*vec3(.047,.065,.098);
}
void main() {
    vec3 n=normalize(vNormal);
    vec3 v=normalize(vec3(0.,0.,3.6)-vWorld);
    if(dot(n,v)<0.) n=-n;
    float nv=max(.005,dot(n,v));
    float fresnel=pow(1.-nv,3.3);
    float metal=vMaterial.x;
    float across=abs(vMaterial.y);
    float energy=uPose.w;
    vec3 reflected=reflect(-v,n);
    vec3 transmitted=refract(-v,n,1./1.46);
    vec3 rough=normalize(reflected+vec3(.05*sin(vMaterial.z*31.),.03*cos(vMaterial.z*28.),0.)*(1.-metal));
    vec3 reflection=studio(rough,energy,.8);
    vec3 transmission=studio(transmitted,energy,.0)*vec3(.44,.55,.78);
    float left=exp(-pow((vWorld.x+.39)*2.8,2.))*exp(-pow((vWorld.y+.10)*1.9,2.));
    float right=exp(-pow((vWorld.x-.46)*3.,2.))*exp(-pow((vWorld.y+.12)*1.6,2.));
    vec3 emissive=energy*(vec3(.86,.29,.075)*left+vec3(.04,.48,.81)*right);
    float edge=pow(across,3.0);
    float outline=smoothstep(.88,1.,across);
    vec3 color=mix(transmission*.47+reflection*(.21+1.05*fresnel),reflection*1.45+vec3(.18,.20,.27), metal);
    color+=emissive*(.14+.43*fresnel+.24*edge)+vec3(.66,.75,.92)*outline*(.06+.17*fresnel);
    float edgeLight=.30+.70*smoothstep(-.55,.85,dot(n,normalize(vec3(-.43,.65,.51))));
    float line=pow(across,12.0)*pow(edgeLight,2.0);
    vec3 bevel=mix(vec3(.60,.78,1.),vec3(1.,.81,.64),left);
    color+=bevel*line*(.20+.32*metal+.23*energy);
    color+=vec3(.83,.87,1.)*pow(1.-abs(dot(n,normalize(vec3(-.42,.56,.71)))),10.)*(.10+.43*metal);
    color+=vRipple*vec3(.24,.37,.58);
    vec2 grid=floor(vec2(vMaterial.z*341.,vMaterial.y*73.));
    float dust=step(.986,fract(sin(mod(dot(grid,vec2(21.31,43.23)),6.283))*127.7));
    color+=dust*energy*(.32+.38*fresnel)*vec3(.60,.80,1.);
    color=vec3(1.)-exp(-color*1.65);
    float alpha=clamp(.38+.40*fresnel+.22*edge+.43*metal,0.,1.);
    gl_FragColor=vec4(color*alpha,alpha);
}
