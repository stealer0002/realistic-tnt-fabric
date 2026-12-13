"""Optional offscreen regression test. Run from the checkout with numpy and moderngl."""
from pathlib import Path
import json
import moderngl as gl
import numpy as np

base = Path("src/port/resources/assets/realistic_tnt/shaders/core/world_effects")
ctx = gl.create_standalone_context(require=330)
print(ctx.info["GL_RENDERER"])
program = ctx.program(vertex_shader=base.with_suffix(".vsh").read_text(),
                      fragment_shader=base.with_suffix(".fsh").read_text())
config = json.loads(base.with_suffix(".json").read_text())
assert set(program) == {"Position"} | {u["name"] for u in config["uniforms"] + config["samplers"]}
vertices = ctx.buffer(np.array([-1,-1,0,3,-1,0,-1,3,0], dtype="f4"))
mesh = ctx.simple_vertex_array(program, vertices, "Position")
w, h = 512, 288
y, x = np.mgrid[0:h, 0:w]
source = np.stack([60+x//4, 70+y//3, 120+(x//8%2)*80, x*0+255], -1).astype("u1")
color = ctx.texture((w,h), 4, source.tobytes())
depth = ctx.texture((w,h), 1, dtype="f4")
depth.filter = (gl.NEAREST,gl.NEAREST)
output = ctx.simple_framebuffer((w,h),components=4)
output.use()
color.use(0)
depth.use(1)
program["Scene"] = 0
program["Depth"] = 1
near, far = 0.05, 1024.0
projection = np.array([[h/w,0,0,0],[0,1,0,0],[0,0,-(far+near)/(far-near),-2*far*near/(far-near)],[0,0,-1,0]])
program["InverseViewProjection"].write(np.linalg.inv(projection).T.astype("f4").tobytes())
program["Weather"] = (0,1,1,10)

def draw(label, wall=False):
    z = np.ones((h,w), dtype="f4")
    if wall:
        z[:,:w//2] = far/(far-near)*(1-near/2)
    depth.write(z.tobytes())
    mesh.render(gl.TRIANGLES)
    image = np.frombuffer(output.read(components=4),dtype="u1").reshape(h,w,4)
    assert ctx.error == "GL_NO_ERROR"
    assert np.all(image[:,:,3] == 255)
    assert np.all(image[:,:,:3].max(axis=2)>0)
    mask = np.any(image != source,axis=2)
    if wall:
        assert not mask[:,:w//2].any(), label
    print(label, mask.sum())
    return mask

assert not draw("idle").any()
program["Origin0"] = (0,-8,-60,0.45)
program["Shape0"] = (16,20,0,0)
fire = draw("fire + shock",True)
assert fire.any() and not fire[0].any()
program["Origin0"] = (0,-8,-60,4)
program["Shape0"] = (16,0,0,0)
cap = draw("mushroom",True)
assert cap[180:].any() and not cap[-1].any()
program["Origin0"] = (0,-8,-60,25)
assert not draw("expired").any()
program["Origin0"] = (0,0,60,1)
assert not draw("behind").any()
program["Origin0"] = (0,0,-1,0.2)
program["Shape0"] = (96,60,0,0)
assert draw("inside").sum() < w*h//2
program["Shape0"] = (0,0,0,0)
program["Weather"] = (1,1,1,10)
assert draw("winter",True).any()
program["Weather"] = (0,1,1,10)
program["Tide0"] = (0,-4,-50,15)
program["Crest0"] = (10,4,1,0)
assert not draw("dry sectors").any()
for i in range(4):
    program["Scale0"+str(i)] = (1,1,1,1)
assert draw("surf",True).any()
program["Crest0"] = (0,0,0,0)
assert not draw("reset").any()


# GameRenderer multiplies view bob into the projection. Translating the eye
# there must agree with moving the event in camera-relative coordinates.
def check_bob(label, uniform, origin):
    dx, dy = 0.19, -0.10
    x, y, z, w = origin
    offset = np.eye(4)
    offset[0, 3], offset[1, 3] = -dx, -dy
    program[uniform] = (x-dx, y-dy, z, w)
    reference = draw(label + " reference", True)
    assert reference.any()
    program[uniform] = origin
    program["InverseViewProjection"].write(np.linalg.inv(projection @ offset).T.astype("f4").tobytes())
    translated = draw(label + " projection translation", True)
    assert np.count_nonzero(reference ^ translated) <= 4, "View bob shifted " + label
    program["InverseViewProjection"].write(np.linalg.inv(projection).T.astype("f4").tobytes())


program["Shape0"] = (16, 20, 0, 0)
check_bob("blast", "Origin0", (0, -8, -60, 0.45))
program["Shape0"] = (0, 0, 0, 0)
program["Crest0"] = (10, 4, 1, 0)
check_bob("wave", "Tide0", (0, -4, -50, 15))
