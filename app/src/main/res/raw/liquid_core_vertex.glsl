precision highp float;
attribute vec3 aPosition;
attribute vec3 aNormal;
attribute vec3 aMaterial;
uniform mediump vec4 uPose;
uniform vec4 uTouch;
uniform float uAspect;
varying mediump vec3 vWorld;
varying mediump vec3 vNormal;
varying mediump vec3 vMaterial;
varying mediump float vRipple;

vec3 rotateX(vec3 p,float a) {
    float c=cos(a),s=sin(a);
    return vec3(p.x,c*p.y-s*p.z,s*p.y+c*p.z);
}
vec3 rotateY(vec3 p,float a) {
    float c=cos(a),s=sin(a);
    return vec3(c*p.x+s*p.z,p.y,-s*p.x+c*p.z);
}
void main() {
    vec3 p=aPosition;
    float time=uPose.z;
    float pulse=uTouch.z;
    float distanceToPress=length(p.xy-uTouch.xy);
    float envelope=exp(-distanceToPress*distanceToPress*7.0)*pulse;
    vRipple=envelope*(0.55+0.45*cos(distanceToPress*19.0-uTouch.w*12.0));
    p.z += 0.045*sin(p.x*3.0+p.y*2.0+time*.85)*sin(time*.43)
        + vRipple*.17 + uPose.w*.055*p.x;
    p.xy += p.xy * (.014*sin(time*.75) + .033*uPose.w);
    vec3 n=normalize(aNormal + vec3(-.05*cos(time*.85+p.x*3.0), .04*sin(time*.8+p.y*2.0), .10*vRipple));
    float rx=.15+uPose.y*.32 + .045*sin(time*.42);
    float ry=-.11+uPose.x*.38;
    p=rotateY(rotateX(p,rx),ry);
    vNormal=rotateY(rotateX(n,rx),ry);
    vWorld=p;
    vMaterial=aMaterial;
    float perspective=1.0/(1.0-p.z*.23);
    gl_Position=vec4(p.x*perspective*uAspect,p.y*perspective,p.z*-.65,1.);
}
