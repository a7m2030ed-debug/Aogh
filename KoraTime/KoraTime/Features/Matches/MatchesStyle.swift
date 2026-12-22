import SwiftUI

/// ألوان تبويب المباريات وصفحة المباراة: خلفية سوداء وبطاقات رمادية ولون
/// أزرق للتحديد. نسخة مطابقة لـ MatchesStyle.kt في أندرويد.
enum MS {
    static let bg = Color.black
    static let bar = Color(red: 0.078, green: 0.082, blue: 0.098)
    static let card = Color(red: 0.110, green: 0.114, blue: 0.133)
    static let cardHigh = Color(red: 0.153, green: 0.157, blue: 0.180)
    static let accent = Color(red: 0.176, green: 0.549, blue: 1.000)
    static let live = KT.live
    static let gold = KT.gold
    static let win = Color(red: 0.184, green: 0.749, blue: 0.443)
    static let text = Color(white: 0.95)
    static let textSecondary = Color(red: 0.635, green: 0.639, blue: 0.667)
    static let textFaint = Color(red: 0.435, green: 0.439, blue: 0.467)
    static let hairline = Color(red: 0.165, green: 0.169, blue: 0.192)
    /// رأس صفحة المباراة: كحلي يذوب في الأسود.
    static let headerTop = Color(red: 0.102, green: 0.157, blue: 0.275)
    static let headerBottom = Color(red: 0.039, green: 0.051, blue: 0.078)
    static let pitch = Color(red: 0.184, green: 0.490, blue: 0.231)
    static let pitchStripe = Color(red: 0.208, green: 0.541, blue: 0.259)
}

extension View {
    /// بطاقة رمادية بزوايا دائرية، بألوان تبويب المباريات.
    func msCard(padding: CGFloat = 14, radius: CGFloat = 12) -> some View {
        self
            .padding(padding)
            .frame(maxWidth: .infinity)
            .background(RoundedRectangle(cornerRadius: radius, style: .continuous).fill(MS.card))
    }
}
