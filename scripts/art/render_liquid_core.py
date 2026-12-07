"""Build the neutral titanium relief used by the live Canvas mesh. Run with blender -b -t 6 -P this file -- output.png."""
import bpy
from math import cos, pi, sin, tau
from mathutils import Vector
import sys

bpy.ops.object.select_all(action='SELECT')
bpy.ops.object.delete(use_global=False)
scene = bpy.context.scene
scene.render.engine = 'CYCLES'
scene.cycles.samples = 48
scene.cycles.use_denoising = False
scene.render.resolution_x = scene.render.resolution_y = 768
scene.render.resolution_percentage = 100
scene.render.film_transparent = True
scene.render.image_settings.color_mode = 'RGBA'
scene.view_settings.view_transform = 'AgX'
scene.view_settings.look = 'AgX - Medium High Contrast'
scene.world.color = (.10, .12, .16)


def titanium(name, color, transmission, roughness):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    shader = mat.node_tree.nodes.get('Principled BSDF')
    for key, value in {'Base Color': (*color, 1), 'Metallic': .62,
                       'Roughness': roughness, 'Transmission Weight': transmission,
                       'Coat Weight': .8, 'Coat Roughness': .11, 'IOR': 1.53}.items():
        shader.inputs[key].default_value = value
    return mat


def relief(name, center, section, width, mat, closed):
    verts, faces = [], []
    steps = 220 if closed else 144
    spans = 12
    for i in range(steps + (not closed)):
        u = i / steps
        p = center(u)
        tangent = (center(u + .0003) - center(u - .0003)).normalized()
        across = tangent.cross(Vector((0, 0, 1))).normalized()
        normal = tangent.cross(across).normalized()
        angle = section(u)
        span = across * cos(angle) + normal * sin(angle)
        crown = tangent.cross(span).normalized()
        for j in range(spans + 1):
            k = 2 * j / spans - 1
            verts.append(p + span * (k * width(u)) + crown * (.073 * (1 - k * k)))
    for i in range(steps):
        nex = (i + 1) % (steps + (not closed))
        for j in range(spans):
            a, b = i * (spans + 1) + j, nex * (spans + 1) + j
            faces.append((a, a + 1, b + 1, b))
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(verts, [], faces)
    mesh.update()
    ob = bpy.data.objects.new(name, mesh)
    scene.collection.objects.link(ob)
    ob.data.materials.append(mat)
    for poly in mesh.polygons:
        poly.use_smooth = True
    solid = ob.modifiers.new('Polished thickness', 'SOLIDIFY')
    solid.thickness = .025
    bevel = ob.modifiers.new('Light on cut edges', 'BEVEL')
    bevel.width, bevel.segments = .014, 3
    return ob


def knot(u):
    t = tau * u
    radial = 1.02 + .33 * cos(3 * t)
    a = 2 * t + pi / 2 + .14
    return Vector((radial * cos(a) + .17 * sin(a), radial * sin(a) * 1.02,
                   .43 * sin(3 * t) + .14 * cos(a)))


relief('Interlaced glass titanium', knot, lambda u: 1.43 * sin(3 * tau * u + .46) + .27,
       lambda u: .235 + .07 * sin(3 * tau * u + .94), titanium('Graphite', (.15, .21, .32), .58, .16), True)

# An asymmetric folded crest, sculpted in four cubic segments.
crease = [(-.91, -.81, .45), (-.67, -.76, .68), (-.45, -.65, .91), (-.27, -.21, .95),
          (-.10, .23, 1.02), (.13, .64, 1.12), (.29, .31, .94),
          (.46, -.03, .85), (.35, -.20, .75), (.76, -.40, .49),
          (.88, -.47, .35), (.95, -.38, .25), (.95, -.28, .26)]


def crest(u):
    i = min(3, max(0, int(u * 4)))
    t = u * 4 - i
    p, q, r, s = [Vector(v) for v in crease[3 * i:3 * i + 4]]
    return p * (1-t)**3 + q * (3*t*(1-t)**2) + r * (3*t*t*(1-t)) + s * t**3


relief('Folded A crest', crest, lambda u: .35 - 2.30 * u + .6 * sin(pi*u),
       lambda u: .009 + .206 * max(0, sin(pi*u))**.53, titanium('Silver titanium', (.36, .41, .55), .31, .13), False)


def area(name, location, color, energy, width, height):
    data = bpy.data.lights.new(name, 'AREA')
    data.shape = 'RECTANGLE'
    data.color, data.energy, data.size, data.size_y = color, energy, width, height
    ob = bpy.data.objects.new(name, data)
    scene.collection.objects.link(ob)
    ob.location = location
    ob.rotation_euler = (-ob.location).to_track_quat('-Z', 'Y').to_euler()


area('Soft silver', (-2, 3.3, 3), (.74, .83, 1), 250, 3.4, .7)
area('White strip', (.4, 1.0, 3.5), (1, .96, .9), 110, .25, 3.4)
area('Copper bounce', (-2.5, -2, .9), (1, .58, .32), 145, 1.1, 2.8)
area('Blue rim', (2.2, .6, .35), (.40, .67, 1), 175, 1.1, 2.2)
area('Rear rim', (0, -3, -1), (.76, .86, 1), 160, 2.2, .7)

bpy.ops.object.camera_add(location=(0, -.01, 7))
scene.camera = bpy.context.object
scene.camera.data.type = 'ORTHO'
scene.camera.data.ortho_scale = 3.38
scene.render.filepath = sys.argv[sys.argv.index('--') + 1]
bpy.ops.render.render(write_still=True)
