// Liquid-glass floating tab bar with a soap-bubble capsule indicator — Flutter reference implementation.
//
// Mirrors the Android/Compose component the app actually uses
// (core/ui/src/main/java/com/yoyo/reminder/core/ui/component/LiquidGlassBar.kt). Parameters: SPEC.md §2.
//
// NOT COMPILED: no Flutter SDK was available where this was written. Build and run it once in your Flutter project.
//
// Usage — the bar must float OVER the page, or BackdropFilter has nothing to blur:
//   Scaffold(
//     extendBody: true,                      // page content runs behind the bar
//     backgroundColor: Colors.transparent,   // no opaque layer between the page and the bar
//     body: motion.listen(child: pages[index]), // scroll drives the dispersion; bottom padding ≈ 60 + 12 + 12
//     bottomNavigationBar: SafeArea(         // SafeArea only adds padding; it paints nothing
//       minimum: const EdgeInsets.fromLTRB(16, 0, 16, 2),
//       child: LiquidGlassNavBar(
//         tabs: const [
//           GlassTab('首页', Icons.home_outlined, Icons.home),
//           GlassTab('月历', Icons.calendar_month_outlined, Icons.calendar_month),
//           GlassTab('课程表', Icons.school_outlined, Icons.school),
//           GlassTab('设置', Icons.settings_outlined, Icons.settings),
//         ],
//         selected: index,
//         onSelect: (i) => setState(() => index = i),
//         onAction: openQuickCreate,
//         primary: const Color(0xFF3F7A6B),
//         motion: motion,                     // final motion = GlassMotion(); in your State
//       ),
//     ),
//   )
// Do NOT wrap the bar in a coloured Container / Material / BottomAppBar: an opaque parent hides the blur.

import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/physics.dart';

class GlassTab {
  const GlassTab(this.label, this.icon, this.selectedIcon);
  final String label;
  final IconData icon;
  final IconData selectedIcon;
}

/// SPEC.md §2 (logical pixels).
class _Spec {
  // Bar
  static const barHeight = 60.0;
  static const barRadius = 30.0;
  static const overflow = 10.0; // room for the rising bubble
  static const blurSigma = 14.4; // backdrop blur, radius 24 (sigma ≈ 0.577·r + 0.5)
  static const veilOpacity = 0.50;
  static const topHighlight = 0.14;
  // Selected capsule: fixed size (a 360-wide bar has 72-wide slots; 74 stays clear of the "+").
  static const pillW = 76.0, pillH = 44.0, pillR = 22.0;
  static const pillBlurSigma = 10.9; // capsule's own backdrop blur, radius 18
  // Lifted (press / drag / switch): taller than the 60 bar, so it overflows its top and bottom by 6.
  static const bubbleW = 96.0, bubbleH = 72.0;
  // Dispersion only with motion: scroll distance for full strength, fade after motion stops.
  static const scrollKick = 140.0 / 2.75;
  static const fadeMs = 520;
  static const magnify = 0.10;
  static const stretchVelocity = 9000.0 / 2.75;
  static const maxStretch = 0.18;
  static const fringeVelocity = 3000.0 / 2.75;
  static const maxFringe = 1.5;
  static const actionHeight = 40.0, actionWidth = 0.84;
  // Floating shadow: blur 34, y 12, 16 % (+ a faint 5 % ambient edge, blur 8).
  static const shadowBlur = 34.0, shadowDy = 12.0, shadowOpacity = 0.16;
  static const ambientBlur = 8.0, ambientOpacity = 0.05;
  static const settleDamping = 0.58; // one light squash on landing, no wobble
}

/// Converts a blur radius (Figma / Android style) to the sigma MaskFilter expects.
double _sigma(double radius) => radius * 0.57735 + 0.5;

class _Look {
  _Look(this.dark);
  final bool dark;
  static _Look of(BuildContext c) => _Look(Theme.of(c).brightness == Brightness.dark);

  Color get veil => dark ? const Color(0xFF1E2321).withOpacity(0.50) : const Color(0xFFFCFBFF).withOpacity(_Spec.veilOpacity);
  Color get restFill => dark ? Colors.white.withOpacity(0.14) : Colors.white.withOpacity(0.55); // frosted, not grey
  Color get lensFill => Colors.white.withOpacity(dark ? 0.08 : 0.30);
  Color get ambient => Colors.black.withOpacity(dark ? 0.30 : _Spec.ambientOpacity);
  Color get drop => Colors.black.withOpacity(dark ? 0.40 : _Spec.shadowOpacity);
  Color get bubbleShadow => Colors.black.withOpacity(dark ? 0.30 : 0.14);
  double get topSheen => dark ? 0.10 : 0.30;
  // Low-saturation pale cyan → lavender → pale pink, shared by bar and capsule.
  static const halo = [Color(0xFFC4F0FF), Color(0xFFDCD4FF), Color(0xFFFFD9EC), Color(0xFFDCD4FF), Color(0xFFC4F0FF)];
  static const fringeA = Color(0xFF9FE7FF), fringeB = Color(0xFFE9C6FF);
}

RRect _rr(Rect r, double radius) => RRect.fromRectAndRadius(r, Radius.circular(math.min(radius, r.height / 2)));

class LiquidGlassNavBar extends StatefulWidget {
  const LiquidGlassNavBar({
    super.key,
    required this.tabs,
    required this.selected,
    required this.onSelect,
    required this.onAction,
    required this.primary,
    this.onPrimary = Colors.white,
    this.textColor = const Color(0xFF1F2321),
    this.motion,
  }) : assert(tabs.length % 2 == 0, 'the action sits in the middle of an even number of tabs');

  final List<GlassTab> tabs;
  final int selected;
  final ValueChanged<int> onSelect;
  final VoidCallback onAction;
  final Color primary, onPrimary, textColor;
  /// Page scroll under the bar (see [GlassMotion.listen]); drives the bar's dispersion. Optional.
  final GlassMotion? motion;

  @override
  State<LiquidGlassNavBar> createState() => _LiquidGlassNavBarState();
}

class _LiquidGlassNavBarState extends State<LiquidGlassNavBar> with TickerProviderStateMixin {
  late final AnimationController _x = AnimationController.unbounded(vsync: this);
  late final AnimationController _lift = AnimationController.unbounded(vsync: this);
  double _slot = 0;
  bool _dragging = false, _placed = false;
  int _goal = 0;
  double? _travelTarget;
  bool _settling = false, _navigated = true;

  int get _half => widget.tabs.length ~/ 2;
  int get _slots => widget.tabs.length + 1;
  int _slotOfTab(int i) => i < _half ? i : i + 1;
  double _centerOf(int i) => (_slotOfTab(i) + 0.5) * _slot;
  int _nearest(double x) {
    var best = 0;
    for (var i = 1; i < widget.tabs.length; i++) {
      if ((_centerOf(i) - x).abs() < (_centerOf(best) - x).abs()) best = i;
    }
    return best;
  }

  bool get _reduceMotion => MediaQuery.of(context).disableAnimations;

  void _spring(AnimationController c, double to, double ratio, double stiffness) {
    final d = SpringDescription.withDampingRatio(mass: 1, stiffness: stiffness, ratio: ratio);
    c.animateWith(SpringSimulation(d, c.value, to, c.velocity));
  }

  @override
  void initState() {
    super.initState();
    _goal = widget.selected;
    _x.addListener(_onTravel);
    widget.motion?._attach(this);
  }

  // Sink back into the capsule at 0.25 slot from the target (under-damped: one small squash on landing);
  // switch the page at 0.15 slot, so a slow first frame of the new page lands on the settle, not the glide.
  void _onTravel() {
    final t = _travelTarget;
    if (t == null || _dragging) return;
    final d = (_x.value - t).abs();
    if (!_settling && d < _slot * 0.25) {
      _settling = true;
      _spring(_lift, 0, _Spec.settleDamping, 520);
    }
    if (!_navigated && d < _slot * 0.15) {
      _navigated = true;
      if (_goal != widget.selected) widget.onSelect(_goal);
    }
  }

  void _travelTo(int tab) {
    _goal = tab;
    final target = _centerOf(tab);
    if (_reduceMotion) {
      _x.value = target;
      _lift.value = 0;
      if (tab != widget.selected) widget.onSelect(tab);
      return;
    }
    _travelTarget = target;
    _settling = false;
    _navigated = false;
    if ((_x.value - target).abs() <= 1) {
      _settling = true;
      _navigated = true;
      _spring(_lift, 0, _Spec.settleDamping, 520);
      if (tab != widget.selected) widget.onSelect(tab);
      return;
    }
    _spring(_lift, 1, 0.85, 900);
    _spring(_x, target, 0.78, 420);
    Future.delayed(const Duration(milliseconds: 300), () {
      if (mounted && !_navigated && _goal == tab) {
        _navigated = true;
        if (tab != widget.selected) widget.onSelect(tab);
      }
    });
  }

  @override
  void didUpdateWidget(LiquidGlassNavBar old) {
    super.didUpdateWidget(old);
    if (widget.selected != old.selected && widget.selected != _goal && _slot > 0) _travelTo(widget.selected);
  }

  @override
  void dispose() {
    _x.dispose();
    _lift.dispose();
    super.dispose();
  }

  int? _tabAt(double x) {
    final s = (x / _slot).floor().clamp(0, _slots - 1);
    if (s == _half) return null; // the "+" pill
    return s < _half ? s : s - 1;
  }

  @override
  Widget build(BuildContext context) {
    final look = _Look.of(context);
    return SizedBox(
      height: _Spec.barHeight + _Spec.overflow * 2,
      child: LayoutBuilder(builder: (context, box) {
        _slot = box.maxWidth / _slots;
        if (!_placed) {
          _x.value = _centerOf(widget.selected);
          _placed = true;
        }
        return Stack(clipBehavior: Clip.none, children: [
          // 1 — frosted capsule (static; RepaintBoundary keeps the blur out of the bubble's per-frame repaints).
          Positioned(left: 0, right: 0, top: _Spec.overflow, height: _Spec.barHeight, child: RepaintBoundary(child: _Capsule(look: look))),
          // 2 — icons + bubble capsule.
          Positioned(
            left: 0, right: 0, top: _Spec.overflow, height: _Spec.barHeight,
            child: GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTapUp: (d) {
                final t = _tabAt(d.localPosition.dx);
                if (t != null && !(t == _goal && t == widget.selected)) _travelTo(t);
              },
              onHorizontalDragStart: (d) {
                if (_reduceMotion || _tabAt(d.localPosition.dx) == null) return;
                _dragging = true;
                _travelTarget = null;
                _spring(_lift, 1, 0.8, 900);
              },
              onHorizontalDragUpdate: (d) {
                if (!_dragging) return;
                final x = d.localPosition.dx.clamp(_slot * 0.5, box.maxWidth - _slot * 0.5).toDouble();
                _spring(_x, x, 0.85, 1400); // trails the finger slightly, like a pulled drop
              },
              onHorizontalDragEnd: (_) {
                if (!_dragging) return;
                _dragging = false;
                final t = _nearest(_x.value);
                if (t == widget.selected) {
                  _goal = t;
                  _travelTarget = _centerOf(t);
                  _settling = false;
                  _navigated = true;
                  _spring(_x, _centerOf(t), 0.78, 420);
                } else {
                  _travelTo(t);
                }
              },
              child: RepaintBoundary(
                child: AnimatedBuilder(
                  animation: Listenable.merge([_x, _lift, if (widget.motion != null) widget.motion!.energy]),
                  builder: (context, _) => _bubbleAndIcons(look, box.maxWidth),
                ),
              ),
            ),
          ),
        ]);
      }),
    );
  }

  Widget _bubbleAndIcons(_Look look, double width) {
    final p = _lift.value.clamp(0.0, 1.2);
    final clear = math.sqrt(p.clamp(0.0, 1.0));
    // Dispersion is driven by motion only: 0 at rest (clean, colourless glass), up to 1 while moving fast.
    final moving = math.min(_x.velocity.abs() / _Spec.fringeVelocity, 1.0);
    final scroll = widget.motion?.energy.value ?? 0.0;
    final stretch = math.min(_x.velocity.abs() / _Spec.stretchVelocity, _Spec.maxStretch);
    final w = (_Spec.pillW + (_Spec.bubbleW - _Spec.pillW) * p) * (1 + stretch);
    final h = (_Spec.pillH + (_Spec.bubbleH - _Spec.pillH) * p) / (1 + stretch * 0.35);
    final cx = _x.value, cy = _Spec.barHeight / 2;
    final lens = Rect.fromCenter(center: Offset(cx, cy), width: w, height: h);
    final row = _IconRow(widget: widget, slot: _slot, lit: _nearest(_x.value));
    return Stack(clipBehavior: Clip.none, children: [
      // The bar's dispersion: only while the page scrolls or the indicator travels.
      Positioned.fill(
        child: IgnorePointer(
          child: CustomPaint(
            painter: _BarDispersionPainter(
              energy: math.max(scroll, moving),
              dx: moving > 0 ? _x.velocity.sign * _Spec.maxFringe * moving : 0,
              dy: (widget.motion?.dir ?? 0) * _Spec.maxFringe * scroll,
            ),
          ),
        ),
      ),
      // The capsule's own frosted window (same material as the bar): blur what is behind it, clipped to its shape.
      Positioned.fromRect(
        rect: lens,
        child: ClipRRect(
          borderRadius: BorderRadius.circular(lens.height / 2),
          child: BackdropFilter(
            filter: ui.ImageFilter.blur(sigmaX: _Spec.pillBlurSigma, sigmaY: _Spec.pillBlurSigma),
            child: const SizedBox.expand(),
          ),
        ),
      ),
      // Shadow + glass body behind; the plain row with the capsule cut out; the (magnified) row inside; optics on top.
      Positioned.fill(child: CustomPaint(painter: _BubbleBackPainter(lens, look, clear, p))),
      ClipPath(clipper: _OutsideLens(lens), child: row),
      ClipPath(
        clipper: _InsideLens(lens),
        child: Transform.scale(scale: 1 + _Spec.magnify * p, origin: Offset(cx - width / 2, cy - _Spec.barHeight / 2), child: row),
      ),
      Positioned.fill(child: IgnorePointer(child: CustomPaint(painter: _BubbleFrontPainter(lens, look, clear, moving, _x.velocity)))),
    ]);
  }
}

class _IconRow extends StatelessWidget {
  const _IconRow({required this.widget, required this.slot, required this.lit});
  final LiquidGlassNavBar widget;
  final double slot;
  final int lit;

  @override
  Widget build(BuildContext context) {
    final half = widget.tabs.length ~/ 2;
    final children = <Widget>[];
    for (var i = 0; i < widget.tabs.length; i++) {
      if (i == half) children.add(SizedBox(width: slot, child: Center(child: _ActionPill(widget: widget, width: slot * _Spec.actionWidth))));
      final t = widget.tabs[i];
      final on = i == lit;
      final color = on ? widget.primary : widget.textColor;
      children.add(SizedBox(
        width: slot,
        child: Semantics(
          selected: i == widget.selected,
          button: true,
          label: t.label,
          child: Column(mainAxisAlignment: MainAxisAlignment.center, children: [
            Icon(on ? t.selectedIcon : t.icon, size: 24, color: color),
            const SizedBox(height: 1),
            Text(t.label, maxLines: 1, overflow: TextOverflow.ellipsis, style: TextStyle(fontSize: 11, fontWeight: FontWeight.w500, color: color)),
          ]),
        ),
      ));
    }
    return Row(children: children);
  }
}

class _ActionPill extends StatelessWidget {
  const _ActionPill({required this.widget, required this.width});
  final LiquidGlassNavBar widget;
  final double width;

  @override
  Widget build(BuildContext context) {
    final p = widget.primary;
    return Semantics(
      button: true,
      label: '新建',
      child: ClipRRect(
        borderRadius: BorderRadius.circular(_Spec.actionHeight / 2),
        child: Material(
          type: MaterialType.transparency,
          child: Ink(
            width: width,
            height: _Spec.actionHeight,
            decoration: BoxDecoration(gradient: LinearGradient(colors: [Color.lerp(p, Colors.white, 0.22)!, p])),
            child: InkWell(
              onTap: widget.onAction,
              child: Stack(children: [
                const Positioned.fill(
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        begin: Alignment.topCenter, end: Alignment.bottomCenter,
                        stops: [0, 0.6], colors: [Color(0x40FFFFFF), Color(0x00FFFFFF)],
                      ),
                    ),
                  ),
                ),
                Center(child: Icon(Icons.add, size: 24, color: widget.onPrimary)),
              ]),
            ),
          ),
        ),
      ),
    );
  }
}

/// The frosted capsule: soft floating shadow (outside the shape only), real backdrop blur, cool-white veil,
/// faint inner shading and a single top rim.
class _Capsule extends StatelessWidget {
  const _Capsule({required this.look});
  final _Look look;

  @override
  Widget build(BuildContext context) {
    return Stack(clipBehavior: Clip.none, children: [
      Positioned.fill(child: CustomPaint(painter: _CapsuleShadowPainter(look))),
      ClipRRect(
        borderRadius: BorderRadius.circular(_Spec.barRadius),
        child: BackdropFilter(
          filter: ui.ImageFilter.blur(sigmaX: _Spec.blurSigma, sigmaY: _Spec.blurSigma),
          child: DecoratedBox(
            decoration: BoxDecoration(color: look.veil),
            // Same material as the capsule: soft top highlight, brighter inner edge, low-saturation halo, one rim.
            child: CustomPaint(painter: _BarGlassPainter(look), child: const SizedBox.expand()),
          ),
        ),
      ),
    ]);
  }
}

class _CapsuleShadowPainter extends CustomPainter {
  _CapsuleShadowPainter(this.look);
  final _Look look;

  @override
  void paint(Canvas canvas, Size size) {
    final shape = _rr(Offset.zero & size, _Spec.barRadius);
    canvas.save();
    canvas.clipPath(Path()
      ..fillType = PathFillType.evenOdd
      ..addRect(Rect.fromLTWH(-80, -80, size.width + 160, size.height + 160))
      ..addRRect(shape)); // outside only: the glass is never darkened
    canvas.drawRRect(shape, Paint()..color = look.ambient..maskFilter = MaskFilter.blur(BlurStyle.normal, _sigma(_Spec.ambientBlur)));
    canvas.drawRRect(shape.shift(const Offset(0, _Spec.shadowDy)), Paint()..color = look.drop..maskFilter = MaskFilter.blur(BlurStyle.normal, _sigma(_Spec.shadowBlur)));
    canvas.restore();
  }

  @override
  bool shouldRepaint(_CapsuleShadowPainter old) => old.look.dark != look.dark;
}

/// The bar's glass, painted over the blurred backdrop and veil (already clipped to the bar by the ClipRRect):
/// soft top highlight, brighter inner edge, low-saturation rainbow halo along the inside of the edge, one top rim.
class _BarGlassPainter extends CustomPainter {
  _BarGlassPainter(this.look);
  final _Look look;

  Paint _stroke(double w, Shader shader, double opacity) => Paint()
    ..style = PaintingStyle.stroke
    ..strokeWidth = w
    ..shader = shader
    ..color = Colors.white.withOpacity(opacity);

  @override
  void paint(Canvas canvas, Size size) {
    final rect = Offset.zero & size;
    final shape = _rr(rect, _Spec.barRadius);
    final d = look.dark;
    // Top highlight: white 0.14 fading out by half height.
    canvas.drawRect(rect, Paint()..shader = LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter, stops: const [0, 0.5],
      colors: [Colors.white.withOpacity(d ? 0.08 : _Spec.topHighlight), Colors.white.withOpacity(0)],
    ).createShader(rect));
    // Brighter inner edge (thick glass bends light at its rim).
    canvas.drawRRect(shape, _stroke(6, LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter,
      colors: [Colors.white.withOpacity(d ? 0.10 : 0.45), Colors.white.withOpacity(d ? 0.04 : 0.20)],
    ).createShader(rect), 1));
    // No rainbow here: at rest the bar is clean glass. _BarDispersionPainter adds colour only while things move.
    // One specular rim, bright on top.
    final rim = rect.deflate(0.5);
    canvas.drawRRect(_rr(rim, _Spec.barRadius), _stroke(1, LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter, stops: const [0, 0.6],
      colors: [Colors.white.withOpacity(d ? 0.30 : 0.85), Colors.white.withOpacity(0.08)],
    ).createShader(rim), 1));
  }

  @override
  bool shouldRepaint(_BarGlassPainter old) => old.look.dark != look.dark;
}

class _BubbleBackPainter extends CustomPainter {
  _BubbleBackPainter(this.lens, this.look, this.clear, this.p);
  final Rect lens;
  final _Look look;
  final double clear, p;

  @override
  void paint(Canvas canvas, Size size) {
    final shape = _rr(lens, lens.height / 2);
    canvas.save();
    canvas.clipPath(Path()
      ..fillType = PathFillType.evenOdd
      ..addRect(lens.inflate(40))
      ..addRRect(shape));
    final a = look.bubbleShadow.opacity * (0.7 + 0.3 * clear);
    canvas.drawRRect(
      shape.shift(const Offset(0, 3)),
      Paint()..color = look.bubbleShadow.withOpacity(a)..maskFilter = MaskFilter.blur(BlurStyle.normal, _sigma(8)),
    );
    canvas.restore();
    canvas.drawRRect(shape, Paint()..color = Color.lerp(look.restFill, look.lensFill, clear)!);
  }

  @override
  bool shouldRepaint(_BubbleBackPainter old) => old.lens != lens || old.clear != clear || old.p != p || old.look.dark != look.dark;
}

class _BubbleFrontPainter extends CustomPainter {
  _BubbleFrontPainter(this.lens, this.look, this.clear, this.moving, this.velocity);
  final Rect lens;
  final _Look look;
  final double clear, moving, velocity;

  Paint _stroke(double w, {Shader? shader, Color color = Colors.white, double opacity = 1}) => Paint()
    ..style = PaintingStyle.stroke
    ..strokeWidth = w
    ..shader = shader
    ..color = color.withOpacity(opacity.clamp(0.0, 1.0));

  @override
  void paint(Canvas canvas, Size size) {
    final shape = _rr(lens, lens.height / 2);
    canvas.save();
    canvas.clipRRect(shape);
    // Edge thickness (top-heavy) and a colourless white inner edge, always on.
    canvas.drawRRect(shape, _stroke(6, shader: LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter,
      colors: [Colors.black.withOpacity(look.dark ? 0.08 : 0.04), Colors.black.withOpacity(0)],
    ).createShader(lens)));
    canvas.drawRRect(shape, _stroke(4, shader: LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter,
      colors: [Colors.white.withOpacity(look.dark ? 0.12 : 0.50), Colors.white.withOpacity(look.dark ? 0.04 : 0.18)],
    ).createShader(lens)));
    // Soap-bubble top highlight: faint white gradient in the upper 55 %, always on.
    final top = Rect.fromLTWH(lens.left, lens.top, lens.width, lens.height * 0.55);
    canvas.drawRect(top, Paint()..shader = LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter,
      colors: [Colors.white.withOpacity(look.topSheen), Colors.white.withOpacity(0)],
    ).createShader(top));
    // Diagonal liquid sheen while lifted.
    canvas.drawRect(lens, Paint()..shader = LinearGradient(
      begin: Alignment.topLeft, end: Alignment.bottomRight, stops: const [0, 0.18, 0.34],
      colors: [Colors.transparent, Colors.white.withOpacity((look.dark ? 0.22 : 0.55) * clear), Colors.transparent],
    ).createShader(lens));
    canvas.restore();
    // Refraction rainbow + dispersion: ONLY while moving, scaled by speed; at rest the glass is colourless.
    if (moving > 0.02) {
      final halo = SweepGradient(colors: _Look.halo).createShader(lens);
      canvas.drawRRect(shape, _stroke(18, shader: halo, opacity: 0.05 * moving));
      canvas.drawRRect(shape, _stroke(13, shader: halo, opacity: 0.09 * moving));
      canvas.drawRRect(shape, _stroke(8, shader: halo, opacity: 0.16 * moving));
      canvas.drawRRect(shape, _stroke(3, shader: halo, opacity: 0.34 * moving));
      final split = moving * _Spec.maxFringe;
      final dir = velocity >= 0 ? 1.0 : -1.0;
      canvas.drawRRect(shape.shift(Offset(split * dir, 0)), _stroke(2, color: _Look.fringeA, opacity: 0.32 * moving));
      canvas.drawRRect(shape.shift(Offset(-split * dir, 0)), _stroke(2, color: _Look.fringeB, opacity: 0.28 * moving));
    }
    // Specular rim, bright on top.
    canvas.drawRRect(shape, _stroke(1, opacity: 0.8 + 0.2 * clear, shader: LinearGradient(
      begin: Alignment.topCenter, end: Alignment.bottomCenter,
      colors: [Colors.white.withOpacity(0.95), Colors.white.withOpacity(0.25)],
    ).createShader(lens)));
  }

  @override
  bool shouldRepaint(_BubbleFrontPainter old) => true; // driven by the animation every frame
}

class _InsideLens extends CustomClipper<Path> {
  _InsideLens(this.lens);
  final Rect lens;
  @override
  Path getClip(Size size) => Path()..addRRect(_rr(lens, lens.height / 2));
  @override
  bool shouldReclip(_InsideLens old) => old.lens != lens;
}

class _OutsideLens extends CustomClipper<Path> {
  _OutsideLens(this.lens);
  final Rect lens;
  @override
  Path getClip(Size size) => Path()
    ..fillType = PathFillType.evenOdd
    ..addRect(Rect.fromLTWH(-40, -40, size.width + 80, size.height + 80))
    ..addRRect(_rr(lens, lens.height / 2));
  @override
  bool shouldReclip(_OutsideLens old) => old.lens != lens;
}

/// Motion of the page under the bar. Dispersion is a refraction effect of movement: at rest the glass shows no colour;
/// scrolling makes faint fringes appear on the bar, which fade out once scrolling stops.
///
///   final motion = GlassMotion();                         // keep in State, dispose() in dispose()
///   body: motion.listen(child: pages[index]),
///   bottomNavigationBar: ... LiquidGlassNavBar(..., motion: motion),
class GlassMotion {
  final ValueNotifier<double> energy = ValueNotifier(0);
  double dir = 1;
  AnimationController? _fade;
  double _from = 0;

  void _attach(TickerProvider vsync) {
    _fade ??= AnimationController(vsync: vsync, duration: const Duration(milliseconds: _Spec.fadeMs))
      ..addListener(() => energy.value = _from * (1 - Curves.easeOut.transform(_fade!.value)));
  }

  void _kick(double delta) {
    _from = math.min(1.0, energy.value + delta / _Spec.scrollKick);
    energy.value = _from;
    _fade?.forward(from: 0);
  }

  Widget listen({required Widget child}) => NotificationListener<ScrollUpdateNotification>(
        onNotification: (n) {
          final d = n.scrollDelta ?? 0;
          if (d != 0) {
            dir = d.sign;
            _kick(d.abs());
          }
          return false; // let the notification continue
        },
        child: child,
      );

  void dispose() {
    _fade?.dispose();
    energy.dispose();
  }
}

/// The bar's dispersion: low-saturation rainbow along the inside of the edge plus split colour fringes, drawn only
/// while [energy] > 0 (page scroll or indicator travel). Clipped to the bar, so it glows inward.
class _BarDispersionPainter extends CustomPainter {
  _BarDispersionPainter({required this.energy, required this.dx, required this.dy});
  final double energy, dx, dy;

  Paint _stroke(double w, {Shader? shader, Color color = Colors.white, required double opacity}) => Paint()
    ..style = PaintingStyle.stroke
    ..strokeWidth = w
    ..shader = shader
    ..color = color.withOpacity(opacity.clamp(0.0, 1.0));

  @override
  void paint(Canvas canvas, Size size) {
    if (energy < 0.02) return;
    final rect = Offset.zero & size;
    final shape = _rr(rect, _Spec.barRadius);
    canvas.save();
    canvas.clipRRect(shape);
    final halo = SweepGradient(colors: _Look.halo).createShader(rect);
    canvas.drawRRect(shape, _stroke(16, shader: halo, opacity: 0.10 * energy));
    canvas.drawRRect(shape, _stroke(9, shader: halo, opacity: 0.18 * energy));
    canvas.drawRRect(shape, _stroke(3, shader: halo, opacity: 0.32 * energy));
    canvas.drawRRect(shape.shift(Offset(dx, dy)), _stroke(2, color: _Look.fringeA, opacity: 0.30 * energy));
    canvas.drawRRect(shape.shift(Offset(-dx, -dy)), _stroke(2, color: _Look.fringeB, opacity: 0.26 * energy));
    canvas.restore();
  }

  @override
  bool shouldRepaint(_BarDispersionPainter old) => old.energy != energy || old.dx != dx || old.dy != dy;
}
