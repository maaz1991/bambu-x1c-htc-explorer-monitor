"""
Parametric FreeCAD 1.1 Generator: HTC Explorer / Pico (A310e) Two-Piece Enclosure & Fixed Stand
Run inside FreeCAD Python console or via `freecadcmd generate_htc_explorer_enclosure.py`
"""

import os
import math
import FreeCAD as App
import Part
import MeshPart

# ===================== KEY PARAMETRIC DIMENSIONS (mm) =========================
PHONE_W         = 57.20   # HTC Explorer A310e official width
PHONE_H         = 102.80  # HTC Explorer A310e official height
PHONE_D         = 12.90   # HTC Explorer A310e official depth
PHONE_CORNER_R  = 12.50   # XY outer corner radius
CLEARANCE_XY    = 0.40    # Per-side XY pocket clearance (+0.80 mm total)
CLEARANCE_Z     = 0.40    # Depth clearance
WALL_THICK      = 3.20    # Enclosure side wall thickness
TILT_FROM_VERT  = 18.0    # Backward tilt angle from vertical (degrees)
USB_CENTER_Y    = 21.30   # Lower-left Micro-USB center from phone bottom edge
PWR_CENTER_X    = 11.40   # Top-right Power button center from centerline (+X)
AUDIO_CENTER_X  = -12.10  # Top-left 3.5mm jack center from centerline (-X)
# ==============================================================================

ROT_X_DEG = 90.0 - TILT_FROM_VERT
ORIGIN_WORLD = App.Vector(0.0, 0.0, 18.0)
PHONE_PLACEMENT = App.Placement(ORIGIN_WORLD, App.Rotation(App.Vector(1, 0, 0), ROT_X_DEG))


def make_rounded_rect_face(x_min, x_max, y_min, y_max, r, z=0.0):
    r = min(r, 0.49 * (x_max - x_min), 0.49 * (y_max - y_min))
    p1 = App.Vector(x_min + r, y_min, z)
    p2 = App.Vector(x_max - r, y_min, z)
    p3 = App.Vector(x_max, y_min + r, z)
    p4 = App.Vector(x_max, y_max - r, z)
    p5 = App.Vector(x_max - r, y_max, z)
    p6 = App.Vector(x_min + r, y_max, z)
    p7 = App.Vector(x_min, y_max - r, z)
    p8 = App.Vector(x_min, y_min + r, z)
    s = math.sqrt(0.5) * r
    c_br = App.Vector(x_max - r + s, y_min + r - s, z)
    c_tr = App.Vector(x_max - r + s, y_max - r + s, z)
    c_tl = App.Vector(x_min + r - s, y_max - r + s, z)
    c_bl = App.Vector(x_min + r - s, y_min + r - s, z)
    edges = [
        Part.LineSegment(p1, p2).toShape(),
        Part.Arc(p2, c_br, p3).toShape(),
        Part.LineSegment(p3, p4).toShape(),
        Part.Arc(p4, c_tr, p5).toShape(),
        Part.LineSegment(p5, p6).toShape(),
        Part.Arc(p6, c_tl, p7).toShape(),
        Part.LineSegment(p7, p8).toShape(),
        Part.Arc(p8, c_bl, p1).toShape(),
    ]
    return Part.Face(Part.Wire(edges))


def to_world(shape):
    s = shape.copy()
    s.Placement = PHONE_PLACEMENT.multiply(s.Placement)
    return s


def build_all(out_dir=None):
    if out_dir is None:
        out_dir = os.path.dirname(os.path.abspath(__file__))

    doc_name = "HTC_Explorer_Stand_Enclosure"
    if doc_name in App.listDocuments():
        App.closeDocument(doc_name)
    doc = App.newDocument(doc_name)

    hw = PHONE_W / 2.0

    # 1. Reference HTC Explorer A310e Body
    phone_core = make_rounded_rect_face(-hw, hw, 0.0, PHONE_H, PHONE_CORNER_R, z=-PHONE_D).extrude(App.Vector(0, 0, PHONE_D))
    rear_e = [e for e in phone_core.Edges if abs(e.BoundBox.ZMin + PHONE_D) < 0.02 and abs(e.BoundBox.ZMax + PHONE_D) < 0.02]
    phone_core = phone_core.makeFillet(3.80, rear_e)
    front_e = [e for e in phone_core.Edges if abs(e.BoundBox.ZMin) < 0.02 and abs(e.BoundBox.ZMax) < 0.02]
    phone_core = phone_core.makeFillet(0.90, front_e)

    lcd_recess = Part.makeBox(45.70, 68.60, 0.25, App.Vector(-22.85, 19.00, -0.15))
    ear_recess = make_rounded_rect_face(-11.0, 11.0, 96.2, 98.2, 0.9, z=-0.40).extrude(App.Vector(0, 0, 0.50))
    pwr_btn = make_rounded_rect_face(PWR_CENTER_X - 5.5, PWR_CENTER_X + 5.5, PHONE_H - 2.3, PHONE_H + 0.85, 1.0, z=-7.50).extrude(App.Vector(0, 0, 2.80))
    vol_dn = make_rounded_rect_face(hw - 1.6, hw + 0.75, 57.50, 68.50, 0.9, z=-7.60).extrude(App.Vector(0, 0, 2.80))
    vol_up = make_rounded_rect_face(hw - 1.6, hw + 0.75, 72.00, 83.50, 0.9, z=-7.60).extrude(App.Vector(0, 0, 2.80))
    cam_ring = Part.makeCylinder(5.25, 1.40, App.Vector(0, 84.50, -PHONE_D - 0.20), App.Vector(0, 0, 1))
    cam_hole = Part.makeCylinder(3.20, 1.80, App.Vector(0, 84.50, -PHONE_D - 0.40), App.Vector(0, 0, 1))
    usb_cut = Part.makeBox(4.50, 8.00, 3.00, App.Vector(-hw - 0.90, USB_CENTER_Y - 4.00, -8.00))
    jack_cut = Part.makeCylinder(1.85, 8.00, App.Vector(AUDIO_CENTER_X, PHONE_H - 6.80, -6.50), App.Vector(0, 1, 0))

    phone_body = phone_core.cut(lcd_recess).cut(ear_recess).fuse([pwr_btn, vol_dn, vol_up, cam_ring]).cut(cam_hole).cut(usb_cut).cut(jack_cut).removeSplitter()
    ref_obj = doc.addObject("Part::Feature", "HTC_Explorer_A310e_Ref")
    ref_obj.Shape = to_world(phone_body)

    # Reference Micro-USB Plug
    usb_tip = Part.makeBox(5.50, 6.90, 2.40, App.Vector(-hw - 2.90, USB_CENTER_Y - 3.45, -6.50 - 1.20))
    boot_box = Part.makeBox(18.20, 11.50, 7.50, App.Vector(-48.00, USB_CENTER_Y - 5.75, -6.50 - 3.75))
    boot_x_edges = [e for e in boot_box.Edges if abs(e.BoundBox.XLength - 18.20) < 0.05]
    boot_box = boot_box.makeFillet(1.60, boot_x_edges)
    cable_stub = Part.makeCylinder(2.00, 14.00, App.Vector(-62.00, USB_CENTER_Y, -6.50), App.Vector(1, 0, 0))
    usb_obj = doc.addObject("Part::Feature", "MicroUSB_Plug_Ref")
    usb_obj.Shape = to_world(usb_tip.fuse([boot_box, cable_stub]).removeSplitter())

    # 2. Part 1: Rear_Stand_Housing
    cav_hw = hw + CLEARANCE_XY
    out_hw = cav_hw + WALL_THICK
    cav_r = PHONE_CORNER_R + CLEARANCE_XY
    out_r = cav_r + WALL_THICK

    outer_shell = make_rounded_rect_face(-out_hw, out_hw, -3.60, PHONE_H + 3.60, out_r, z=-16.10).extrude(App.Vector(0, 0, 16.20))
    rear_oe = [e for e in outer_shell.Edges if abs(e.BoundBox.ZMin + 16.10) < 0.03 and abs(e.BoundBox.ZMax + 16.10) < 0.03]
    outer_shell = outer_shell.makeChamfer(2.00, rear_oe)

    base_plate = make_rounded_rect_face(-35.00, 35.00, -7.00, 62.00, 12.00, z=0.00).extrude(App.Vector(0, 0, 6.00))
    top_be = [e for e in base_plate.Edges if abs(e.BoundBox.ZMin - 6.00) < 0.03 and abs(e.BoundBox.ZMax - 6.00) < 0.03]
    base_plate = base_plate.makeChamfer(1.50, top_be)

    ped_riser = Part.Face(Part.makePolygon([
        App.Vector(-22.00, 0.20, 4.00),
        App.Vector(-22.00, 22.00, 4.00),
        App.Vector(-22.00, 20.00, 26.00),
        App.Vector(-22.00, 2.20, 19.50),
        App.Vector(-22.00, 0.20, 4.00),
    ])).extrude(App.Vector(44.00, 0, 0))

    buttress_L = Part.Face(Part.makePolygon([
        App.Vector(-27.00, 10.00, 4.00),
        App.Vector(-27.00, 57.50, 4.00),
        App.Vector(-27.00, 55.50, 8.50),
        App.Vector(-27.00, 29.00, 66.00),
        App.Vector(-27.00, 20.00, 66.00),
        App.Vector(-27.00, 2.00, 18.00),
        App.Vector(-27.00, 10.00, 4.00),
    ])).extrude(App.Vector(7.50, 0, 0))
    buttress_R = buttress_L.copy()
    buttress_R.translate(App.Vector(46.50, 0, 0))

    clip_outer = Part.makeCylinder(4.60, 12.00, App.Vector(-30.50, 32.00, 9.20), App.Vector(0, 1, 0))
    clip_stem = Part.makeBox(7.00, 12.00, 5.50, App.Vector(-31.50, 32.00, 4.00))
    cable_clip = clip_outer.fuse(clip_stem).cut(
        Part.makeCylinder(2.45, 14.00, App.Vector(-30.50, 31.00, 9.20), App.Vector(0, 1, 0))
    ).cut(Part.makeBox(4.00, 14.00, 3.10, App.Vector(-35.20, 31.00, 7.65)))

    housing_world = to_world(outer_shell).fuse([base_plate, ped_riser, buttress_L, buttress_R, cable_clip]).removeSplitter()
    housing_world = housing_world.cut(to_world(Part.makeBox(90.0, 30.0, 25.0, App.Vector(-45.0, -33.6, -0.60))))
    housing_world = housing_world.cut(Part.makeBox(200.0, 200.0, 30.0, App.Vector(-100.0, -100.0, -30.0)))

    cav_local = make_rounded_rect_face(-cav_hw, cav_hw, -CLEARANCE_XY, PHONE_H + CLEARANCE_XY, cav_r, z=-(PHONE_D + CLEARANCE_Z)).extrude(App.Vector(0, 0, 16.0))
    cav_re = [e for e in cav_local.Edges if abs(e.BoundBox.ZMin + (PHONE_D + CLEARANCE_Z)) < 0.03 and abs(e.BoundBox.ZMax + (PHONE_D + CLEARANCE_Z)) < 0.03]
    cav_local = cav_local.makeFillet(3.00, cav_re)

    vol_relief = make_rounded_rect_face(cav_hw - 1.0, cav_hw + 1.35, 55.50, 85.50, 1.00, z=-8.90).extrude(App.Vector(0, 0, 5.40))
    rabbet_shelf = make_rounded_rect_face(-30.65, 30.65, -2.05, 104.85, 14.15, z=-2.90).extrude(App.Vector(0, 0, 5.00))
    snap_grooves = [
        Part.makeCylinder(0.55, 20.00, App.Vector(-30.52, 44.00, -1.55), App.Vector(0, 1, 0)),
        Part.makeCylinder(0.55, 20.00, App.Vector( 30.52, 24.00, -1.55), App.Vector(0, 1, 0)),
        Part.makeCylinder(0.55, 15.00, App.Vector(-14.00, 104.72, -1.55), App.Vector(1, 0, 0)),
        Part.makeCylinder(0.55, 20.00, App.Vector(-10.00, -1.92, -1.55), App.Vector(1, 0, 0)),
    ]

    def make_yz_slot(x0, dx, y_min, y_max, z_min, z_max, r):
        f = make_rounded_rect_face(y_min, y_max, z_min, z_max, r, z=0.0)
        rot = App.Rotation(App.Vector(0, 0, 1), 90).multiply(App.Rotation(App.Vector(1, 0, 0), 90))
        f.Placement = App.Placement(App.Vector(x0, 0, 0), rot)
        return f.extrude(App.Vector(dx, 0, 0))

    def make_xz_slot(y0, dy, x_min, x_max, z_min, z_max, r):
        f = make_rounded_rect_face(x_min, x_max, z_min, z_max, r, z=0.0)
        f.Placement = App.Placement(App.Vector(0, y0, 0), App.Rotation(App.Vector(1, 0, 0), 90))
        return f.extrude(App.Vector(0, dy, 0))

    usb_thru = make_yz_slot(-35.00, 8.00, USB_CENTER_Y - 7.30, USB_CENTER_Y + 7.30, -11.10, -1.90, 2.00)
    usb_boot = make_yz_slot(-35.00, 4.60, USB_CENTER_Y - 8.90, USB_CENTER_Y + 8.90, -11.90, -1.20, 2.60)
    pwr_thru = make_xz_slot(101.50, 7.00, PWR_CENTER_X - 7.30, PWR_CENTER_X + 7.30, -9.90, -2.20, 1.80)
    pwr_rec  = make_xz_slot(104.70, 4.00, PWR_CENTER_X - 8.90, PWR_CENTER_X + 8.90, -10.90, -1.30, 2.50)
    aud_thru = Part.makeCylinder(3.40, 8.00, App.Vector(AUDIO_CENTER_X, 101.50, -6.50), App.Vector(0, 1, 0))
    pry_slot = Part.makeBox(14.00, 3.20, 1.60, App.Vector(-7.00, -5.00, -1.10))

    rear_cuts = [make_rounded_rect_face(u_c - 1.50, u_c + 1.50, 28.00, 64.00, 1.45, z=-18.00).extrude(App.Vector(0, 0, 6.00))
                 for u_c in [-14.0, -8.4, -2.8, 2.8, 8.4, 14.0]]
    rear_cuts.append(Part.makeCylinder(6.50, 6.00, App.Vector(0.0, 84.50, -18.00), App.Vector(0, 0, 1)))
    rear_cuts.append(make_rounded_rect_face(8.00, 13.20, 78.50, 89.50, 2.40, z=-18.00).extrude(App.Vector(0, 0, 6.00)))

    all_cuts = [cav_local, vol_relief, rabbet_shelf, usb_thru, usb_boot, pwr_thru, pwr_rec, aud_thru, pry_slot] + snap_grooves + rear_cuts
    housing_world = housing_world.cut(Part.makeCompound([to_world(c) for c in all_cuts]))
    for fx, fy in [(-22.0, 4.0), (22.0, 4.0), (-22.0, 49.0), (22.0, 49.0)]:
        housing_world = housing_world.cut(Part.makeCylinder(5.20, 0.80, App.Vector(fx, fy, -0.05), App.Vector(0, 0, 1)))

    rear_obj = doc.addObject("Part::Feature", "Rear_Stand_Housing")
    rear_obj.Shape = housing_world.removeSplitter()

    # 3. Part 2: Front_Bezel_Cover
    bezel_plate = make_rounded_rect_face(-out_hw, out_hw, -3.60, PHONE_H + 3.60, out_r, z=0.10).extrude(App.Vector(0, 0, 2.50))
    fo_e = [e for e in bezel_plate.Edges if abs(e.BoundBox.ZMin - 2.60) < 0.03 and abs(e.BoundBox.ZMax - 2.60) < 0.03]
    bezel_plate = bezel_plate.makeChamfer(1.10, fo_e)

    skirt_outer = make_rounded_rect_face(-30.45, 30.45, -1.85, 104.65, 13.95, z=-2.55).extrude(App.Vector(0, 0, 2.65))
    skirt_inner = make_rounded_rect_face(-29.15, 29.15, -0.55, 103.35, 12.65, z=-3.00).extrude(App.Vector(0, 0, 3.20))
    snap_beads = [
        Part.makeCylinder(0.55, 18.00, App.Vector(-30.35, 45.00, -1.55), App.Vector(0, 1, 0)),
        Part.makeCylinder(0.55, 18.00, App.Vector( 30.35, 25.00, -1.55), App.Vector(0, 1, 0)),
        Part.makeCylinder(0.55, 13.00, App.Vector(-13.00, 104.55, -1.55), App.Vector(1, 0, 0)),
        Part.makeCylinder(0.55, 18.00, App.Vector( -9.00, -1.75, -1.55), App.Vector(1, 0, 0)),
    ]
    skirt = skirt_outer.cut(skirt_inner).fuse(snap_beads).cut(skirt_inner)
    for kf in [
        Part.makeBox(6.00, 6.00, 3.00, App.Vector(-32.00,  7.00, -2.80)),
        Part.makeBox(6.00, 6.00, 3.00, App.Vector( 26.00,  8.00, -2.80)),
        Part.makeBox(6.00, 6.00, 3.00, App.Vector(-32.00, 88.80, -2.80)),
        Part.makeBox(6.00, 6.00, 3.00, App.Vector( 26.00, 88.80, -2.80)),
        Part.makeBox(18.60, 6.00, 3.00, App.Vector(PWR_CENTER_X - 9.30, 101.00, -2.80)),
        Part.makeBox(6.00, 18.80, 3.00, App.Vector(-32.00, USB_CENTER_Y - 9.40, -2.80)),
    ]:
        skirt = skirt.cut(kf)

    win_thru = make_rounded_rect_face(-23.80, 23.80, 8.50, 89.00, 3.20, z=-1.00).extrude(App.Vector(0, 0, 4.00))
    win_bevel = Part.makeLoft([
        make_rounded_rect_face(-23.80, 23.80, 8.50, 89.00, 3.20, z=1.00).OuterWire,
        make_rounded_rect_face(-25.40, 25.40, 6.90, 90.60, 4.80, z=2.65).OuterWire,
    ], True, True)
    ear_slot = make_rounded_rect_face(-11.00, 11.00, 96.00, 98.40, 1.15, z=-1.00).extrude(App.Vector(0, 0, 4.00))
    bezel_local = bezel_plate.fuse(skirt).cut(win_thru).cut(win_bevel).cut(ear_slot).removeSplitter()

    bezel_obj = doc.addObject("Part::Feature", "Front_Bezel_Cover")
    bezel_obj.Shape = to_world(bezel_local)

    bezel_print = bezel_local.copy()
    bezel_print.Placement = App.Placement(App.Vector(0, -51.40, 2.60), App.Rotation(App.Vector(0, 1, 0), 180))

    doc.recompute()
    os.makedirs(out_dir, exist_ok=True)
    doc.saveAs(os.path.join(out_dir, "HTC_Explorer_Stand_Enclosure.FCStd"))

    Part.export([rear_obj, bezel_obj, ref_obj, usb_obj], os.path.join(out_dir, "HTC_Explorer_Full_Assembly.step"))
    Part.export([ref_obj], os.path.join(out_dir, "HTC_Explorer_A310e_Reference.step"))
    Part.export([rear_obj], os.path.join(out_dir, "Part1_Rear_Stand_Housing.step"))
    bezel_print.exportStep(os.path.join(out_dir, "Part2_Front_Bezel_PrintFlat.step"))

    for fname, shp in [
        ("Part1_Rear_Stand_Housing_PrintReady.stl", rear_obj.Shape),
        ("Part2_Front_Bezel_PrintReady.stl", bezel_print),
        ("HTC_Explorer_A310e_Reference.stl", ref_obj.Shape),
    ]:
        MeshPart.meshFromShape(Shape=shp, LinearDeflection=0.03, AngularDeflection=0.15, Relative=False).write(os.path.join(out_dir, fname))


if __name__ == "__main__":
    build_all()
