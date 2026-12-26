import SwiftUI

/// لوحة ألوان التطبيق كله بأسلوب 365: خلفية سوداء وبطاقات رمادية وأزرق
/// للتحديد. مطابقة لنسخة أندرويد حرفياً، ولـ MS في تبويب المباريات.
enum KT {
    static let bg = Color.black
    static let bgSoft = Color(red: 0.078, green: 0.082, blue: 0.098)
    static let card = Color(red: 0.110, green: 0.114, blue: 0.133)
    static let cardHigh = Color(red: 0.153, green: 0.157, blue: 0.180)
    static let accent = Color(red: 0.176, green: 0.549, blue: 1.000)
    static let accentDim = Color(red: 0.122, green: 0.373, blue: 0.690)
    static let live = Color(red: 1.000, green: 0.290, blue: 0.333)
    static let gold = Color(red: 1.000, green: 0.780, blue: 0.294)
    static let text = Color(white: 0.95)
    static let textSecondary = Color(red: 0.635, green: 0.639, blue: 0.667)
    static let textFaint = Color(red: 0.435, green: 0.439, blue: 0.467)
    static let hairline = Color(red: 0.165, green: 0.169, blue: 0.192)

    static let backdrop = LinearGradient(
        colors: [KT.bg, KT.bg],
        startPoint: .top,
        endPoint: .bottom
    )

    static let accentGradient = LinearGradient(
        colors: [KT.accent, KT.accentDim],
        startPoint: .topTrailing,
        endPoint: .bottomLeading
    )
}

/// خلفية موحّدة لكل التبويبات.
struct KTBackground: View {
    var body: some View {
        KT.bg.ignoresSafeArea()
    }
}

struct KTCard: ViewModifier {
    var padding: CGFloat = 14
    var radius: CGFloat = 18

    func body(content: Content) -> some View {
        content
            .padding(padding)
            .background(
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .fill(KT.card)
            )
            .overlay(
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .stroke(KT.hairline, lineWidth: 1)
            )
    }
}

extension View {
    func ktCard(padding: CGFloat = 14, radius: CGFloat = 18) -> some View {
        modifier(KTCard(padding: padding, radius: radius))
    }

    /// يخفي لوحة المفاتيح عند السحب داخل قائمة بحث.
    func ktDismissKeyboardOnScroll() -> some View {
        scrollDismissesKeyboard(.immediately)
    }
}
