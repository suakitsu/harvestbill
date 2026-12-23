import SwiftData
import SwiftUI

@main
struct HarvestBillApp: App {
    @State private var viewModel = LedgerViewModel()

    var body: some Scene {
        WindowGroup {
            ContentView(viewModel: viewModel)
                .preferredColorScheme(.light)
        }
        .modelContainer(for: [LedgerBook.self, BillTransaction.self])
    }
}
