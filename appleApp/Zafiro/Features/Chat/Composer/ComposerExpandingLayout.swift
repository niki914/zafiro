import SwiftUI

struct ComposerExpandingLayout: Layout {
    let isExpanded: Bool
    let horizontalSpacing: CGFloat
    let verticalSpacing: CGFloat
    let expandedTopPadding: CGFloat
    let compactMinHeight: CGFloat

    init(
        isExpanded: Bool,
        horizontalSpacing: CGFloat = 10,
        verticalSpacing: CGFloat = 10,
        expandedTopPadding: CGFloat = 4,
        compactMinHeight: CGFloat = 44
    ) {
        self.isExpanded = isExpanded
        self.horizontalSpacing = horizontalSpacing
        self.verticalSpacing = verticalSpacing
        self.expandedTopPadding = expandedTopPadding
        self.compactMinHeight = compactMinHeight
    }

    func sizeThatFits(
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout ()
    ) -> CGSize {
        guard subviews.count == 3 else {
            return subviews.first?.sizeThatFits(proposal) ?? .zero
        }

        let containerWidth = proposal.width ?? 320
        let attachSize = subviews[0].sizeThatFits(.unspecified)
        let actionSize = subviews[2].sizeThatFits(.unspecified)

        if isExpanded {
            let inputSize = subviews[1].sizeThatFits(
                ProposedViewSize(width: containerWidth, height: nil)
            )
            let bottomRowHeight = max(attachSize.height, actionSize.height)
            let totalHeight = expandedTopPadding + inputSize.height + verticalSpacing + bottomRowHeight
            return CGSize(width: containerWidth, height: max(compactMinHeight, totalHeight))
        } else {
            let inputWidth = max(
                0,
                containerWidth - attachSize.width - actionSize.width - horizontalSpacing * 2
            )
            let inputSize = subviews[1].sizeThatFits(
                ProposedViewSize(width: inputWidth, height: nil)
            )
            let rowHeight = max(compactMinHeight, attachSize.height, actionSize.height, inputSize.height)
            return CGSize(width: containerWidth, height: rowHeight)
        }
    }

    func placeSubviews(
        in bounds: CGRect,
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout ()
    ) {
        guard subviews.count == 3 else {
            subviews.first?.place(at: bounds.origin, proposal: proposal)
            return
        }

        let attachSize = subviews[0].sizeThatFits(.unspecified)
        let actionSize = subviews[2].sizeThatFits(.unspecified)

        if isExpanded {
            let inputProposal = ProposedViewSize(width: bounds.width, height: nil)

            subviews[1].place(
                at: CGPoint(x: bounds.minX, y: bounds.minY + expandedTopPadding),
                anchor: .topLeading,
                proposal: inputProposal
            )

            let bottomRowHeight = max(attachSize.height, actionSize.height)
            let bottomRowMidY = bounds.maxY - bottomRowHeight / 2

            subviews[0].place(
                at: CGPoint(x: bounds.minX, y: bottomRowMidY),
                anchor: .leading,
                proposal: ProposedViewSize(attachSize)
            )

            subviews[2].place(
                at: CGPoint(x: bounds.maxX, y: bottomRowMidY),
                anchor: .trailing,
                proposal: ProposedViewSize(actionSize)
            )
        } else {
            let midY = bounds.midY
            let inputWidth = max(
                0,
                bounds.width - attachSize.width - actionSize.width - horizontalSpacing * 2
            )
            let inputProposal = ProposedViewSize(width: inputWidth, height: nil)

            subviews[0].place(
                at: CGPoint(x: bounds.minX, y: midY),
                anchor: .leading,
                proposal: ProposedViewSize(attachSize)
            )

            subviews[1].place(
                at: CGPoint(x: bounds.minX + attachSize.width + horizontalSpacing, y: midY),
                anchor: .leading,
                proposal: inputProposal
            )

            subviews[2].place(
                at: CGPoint(x: bounds.maxX, y: midY),
                anchor: .trailing,
                proposal: ProposedViewSize(actionSize)
            )
        }
    }
}
