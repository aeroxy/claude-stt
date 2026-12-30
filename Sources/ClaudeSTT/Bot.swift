import Foundation

/// One frame of the bot, as changes from standing still, on the same 16 x 10 grid as Pixels.bot (y grows downward).
struct Pose {
    var lift: CGFloat = 0                               // the whole bot up (+) or down (-)
    var squat: CGFloat = 0                              // the top of the body pushed down
    var look: CGFloat = 0                               // eyes left (-) or right (+)
    var shut = false
    var arms: (left: CGFloat, right: CGFloat) = (4, 4)  // each arm's top row: 4 rests, smaller is higher
    var legs: [CGFloat] = [2, 2, 2, 2]                  // each leg's length
    var zs: [CGPoint] = []                              // the sleeping z's

    var body: [CGRect] {
        var rects = [CGRect(x: 2, y: squat, width: 12, height: 8 - squat)]
        // The headphones are where the arms rest, so an arm only shows once it's raised, reaching out from behind its cup.
        if arms.left < 4 { rects.append(CGRect(x: -3, y: arms.left + squat, width: 5, height: 2)) }
        if arms.right < 4 { rects.append(CGRect(x: 14, y: arms.right + squat, width: 5, height: 2)) }
        for (x, length) in zip([3, 5, 10, 12] as [CGFloat], legs) where length > 0 {
            rects.append(CGRect(x: x, y: 8, width: 1, height: length))
        }
        return rects.map { $0.offsetBy(dx: 0, dy: -lift) }
    }

    var eyes: [CGRect] {
        ([4, 11] as [CGFloat]).map { CGRect(x: $0 + look, y: (shut ? 3 : 2) + squat - lift, width: 1, height: shut ? 1 : 2) }
    }

    /// What's on its head moves with the top of its body.
    func worn(_ rects: [CGRect]) -> [CGRect] { rects.map { $0.offsetBy(dx: 0, dy: squat - lift) } }

    /// A 4 x 4 pixel z at each point.
    var extras: [CGRect] {
        zs.flatMap { z in
            [CGRect(x: z.x, y: z.y, width: 4, height: 1), CGRect(x: z.x + 2, y: z.y + 1, width: 1, height: 1),
             CGRect(x: z.x + 1, y: z.y + 2, width: 1, height: 1), CGRect(x: z.x, y: z.y + 3, width: 4, height: 1)]
        }
    }
}

/// What the bot gets up to, as poses held for a number of ticks at 12 a second.
enum Routine {
    typealias Frames = [(Pose, Int)]

    private static let tucked: [CGFloat] = [1, 1, 1, 1]
    private static func times(_ count: Int, _ frames: Frames) -> Frames { Array(repeating: frames, count: count).flatMap { $0 } }

    static let blink: Frames = [(Pose(shut: true), 2)]
    static let glance: Frames = [(Pose(look: -1), 10), (Pose(), 3), (Pose(look: 1), 10)]
    static let peekLeft: Frames = [(Pose(look: -1), 18)]
    static let peekRight: Frames = [(Pose(look: 1), 18)]
    static let hop: Frames = [(Pose(squat: 1), 2), (Pose(lift: 1, legs: tucked), 2), (Pose(lift: 2, legs: tucked), 3), (Pose(lift: 1, legs: tucked), 2), (Pose(squat: 1), 2)]
    static let wave: Frames = [(Pose(arms: (4, 2)), 3)] + times(3, [(Pose(arms: (4, 1)), 3), (Pose(arms: (4, 2)), 3)])
    static let stretch: Frames = [(Pose(arms: (2, 2)), 3), (Pose(lift: 1, shut: true, arms: (1, 1)), 12), (Pose(arms: (2, 2)), 3)]
    static let tap: Frames = times(4, [(Pose(legs: [1, 2, 2, 2]), 2), (Pose(), 2)])
    static let dance: Frames = times(4, [(Pose(arms: (2, 4), legs: [1, 2, 1, 2]), 3), (Pose(arms: (4, 2), legs: [2, 1, 2, 1]), 3)])

    /// Picked from at random while idle; blinking is the most common.
    static let fidgets = [blink, blink, blink, glance, peekLeft, peekRight, hop, wave, stretch, tap, dance]

    /// Loops: eyes shut, squatting, z's drifting up and away.
    static let sleep: Frames = {
        let z = [CGPoint(x: 15, y: -5), CGPoint(x: 19, y: -10), CGPoint(x: 23, y: -15)]
        return [[z[0]], [z[0], z[1]], z, [z[1], z[2]], [z[2]], []].map { (Pose(squat: 1, shut: true, zs: $0), 8) }
    }()
    static let wake: Frames = [(Pose(), 3), (Pose(look: -1), 5), (Pose(look: 1), 5), (Pose(), 2)] + hop

    /// Loops while being dragged: arms up, legs kicking.
    static let dangle: Frames = [(Pose(lift: -1, arms: (1, 1), legs: [2, 1, 2, 1]), 3), (Pose(lift: -1, arms: (1, 1), legs: [1, 2, 1, 2]), 3)]
    static let land: Frames = [(Pose(squat: 1, legs: tucked), 3), (Pose(squat: 1), 2)]
}
