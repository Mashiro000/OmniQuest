import AppKit
import SwiftUI

enum LibraryCommand: String {
    case launch = "在头显中启动"
    case details = "显示简介"
    case stop = "强制停止"
    case mappings = "关闭按键映射"
    case favorite = "收藏"
    case unfavorite = "取消收藏"
    case copy = "复制包名"
    case export = "导出安装包…"
    case uninstall = "卸载…"
}

private final class AppTile: NSCollectionViewItem {
    private let selection = NSVisualEffectView()
    private let caption = NSTextField(wrappingLabelWithString: "")
    private let picture = NSImageView()
    private let star = NSImageView()

    override func loadView() {
        view = NSView()
        selection.material = .selection
        selection.blendingMode = .withinWindow
        selection.state = .followsWindowActiveState
        selection.isHidden = true
        picture.imageScaling = .scaleProportionallyUpOrDown
        caption.alignment = .center
        caption.maximumNumberOfLines = 2
        caption.lineBreakMode = .byWordWrapping
        caption.cell?.truncatesLastVisibleLine = true
        caption.isSelectable = false
        star.image = NSImage(systemSymbolName: "star.fill", accessibilityDescription: "已收藏")
        star.contentTintColor = .systemYellow
        for child in [selection, picture, caption, star] as [NSView] {
            child.translatesAutoresizingMaskIntoConstraints = false
            view.addSubview(child)
        }
        NSLayoutConstraint.activate([
            selection.topAnchor.constraint(equalTo: view.topAnchor),
            selection.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            selection.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            selection.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            picture.topAnchor.constraint(equalTo: view.topAnchor, constant: 8),
            picture.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            picture.widthAnchor.constraint(equalToConstant: 68),
            picture.heightAnchor.constraint(equalToConstant: 68),
            caption.topAnchor.constraint(equalTo: picture.bottomAnchor, constant: 7),
            caption.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 3),
            caption.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -3),
            star.topAnchor.constraint(equalTo: view.topAnchor, constant: 5),
            star.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -4)
        ])
    }

    override var isSelected: Bool {
        didSet {
            selection.isHidden = !isSelected
            caption.textColor = isSelected ? .selectedMenuItemTextColor : .labelColor
        }
    }

    func configure(_ app: QuestAppItem, favorite: Bool) {
        _ = view
        caption.stringValue = app.displayName
        picture.image = app.iconURL.flatMap { NSImage(contentsOf: $0) }
            ?? NSImage(systemSymbolName: app.fallbackIcon, accessibilityDescription: nil)
        star.isHidden = !favorite
        view.toolTip = "\(app.displayName)\n\(app.packageName)\n\(app.versionText) · \(app.sizeText)"
        view.setAccessibilityLabel(app.displayName)
    }
}

final class LibraryCollection: NSCollectionView {
    var menuBuilder: ((Set<IndexPath>) -> NSMenu?)?
    var openItem: (() -> Void)?

    override func menu(for event: NSEvent) -> NSMenu? {
        guard let path = indexPathForItem(at: convert(event.locationInWindow, from: nil)) else { return nil }
        if !selectionIndexPaths.contains(path) { selectionIndexPaths = [path] }
        return menuBuilder?(selectionIndexPaths)
    }

    override func keyDown(with event: NSEvent) {
        if event.keyCode == 36 || event.keyCode == 76 { openItem?() }
        else { super.keyDown(with: event) }
    }
}

struct AppGrid: NSViewRepresentable {
    let items: [QuestAppItem]
    let favorites: Set<String>
    @Binding var selected: Set<String>
    let commands: ([QuestAppItem]) -> [LibraryCommand]
    let perform: (LibraryCommand, [QuestAppItem]) -> Void

    class Coordinator: NSObject, NSCollectionViewDataSource, NSCollectionViewDelegate {
        var grid: AppGrid
        weak var collection: LibraryCollection?
        var applying = false
        init(_ grid: AppGrid) { self.grid = grid }

        func collectionView(_ collectionView: NSCollectionView, numberOfItemsInSection section: Int) -> Int {
            grid.items.count
        }

        func collectionView(_ collectionView: NSCollectionView, itemForRepresentedObjectAt indexPath: IndexPath) -> NSCollectionViewItem {
            let tile = collectionView.makeItem(withIdentifier: .init("app"), for: indexPath) as! AppTile
            let item = grid.items[indexPath.item]
            tile.configure(item, favorite: grid.favorites.contains(item.id))
            return tile
        }

        func selection(_ paths: Set<IndexPath>) -> [QuestAppItem] {
            paths.sorted().compactMap { grid.items.indices.contains($0.item) ? grid.items[$0.item] : nil }
        }

        func sync() {
            guard !applying, let collection else { return }
            grid.selected = Set(selection(collection.selectionIndexPaths).map(\.id))
        }

        func collectionView(_ collectionView: NSCollectionView, didSelectItemsAt indexPaths: Set<IndexPath>) { sync() }
        func collectionView(_ collectionView: NSCollectionView, didDeselectItemsAt indexPaths: Set<IndexPath>) { sync() }

        @objc func open() {
            guard let collection else { return }
            let items = selection(collection.selectionIndexPaths)
            if items.count == 1 { grid.perform(.launch, items) }
        }

        func menu(_ paths: Set<IndexPath>) -> NSMenu {
            sync()
            let items = selection(paths)
            let menu = NSMenu()
            for command in grid.commands(items) {
                if command == .uninstall { menu.addItem(.separator()) }
                let entry = menu.addItem(withTitle: command.rawValue, action: #selector(invoke(_:)), keyEquivalent: "")
                entry.target = self
                entry.representedObject = command
            }
            return menu
        }

        @objc func invoke(_ sender: NSMenuItem) {
            guard let command = sender.representedObject as? LibraryCommand, let collection else { return }
            grid.perform(command, selection(collection.selectionIndexPaths))
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: Context) -> NSScrollView {
        let scroll = NSScrollView()
        scroll.hasVerticalScroller = true
        scroll.autohidesScrollers = true
        let collection = LibraryCollection()
        let layout = NSCollectionViewFlowLayout()
        layout.itemSize = NSSize(width: 110, height: 122)
        layout.minimumInteritemSpacing = 6
        layout.minimumLineSpacing = 12
        layout.sectionInset = NSEdgeInsets(top: 16, left: 18, bottom: 16, right: 18)
        collection.collectionViewLayout = layout
        collection.register(AppTile.self, forItemWithIdentifier: .init("app"))
        collection.isSelectable = true
        collection.allowsMultipleSelection = true
        collection.allowsEmptySelection = true
        collection.autoresizingMask = [.width]
        let owner = context.coordinator
        collection.dataSource = owner
        collection.delegate = owner
        owner.collection = collection
        collection.menuBuilder = { [weak owner] in owner?.menu($0) }
        collection.openItem = { [weak owner] in owner?.open() }
        let doubleClick = NSClickGestureRecognizer(target: owner, action: #selector(Coordinator.open))
        doubleClick.numberOfClicksRequired = 2
        collection.addGestureRecognizer(doubleClick)
        scroll.documentView = collection
        return scroll
    }

    func updateNSView(_ scroll: NSScrollView, context: Context) {
        let owner = context.coordinator
        guard let collection = owner.collection else { return }
        let previous = owner.grid
        owner.applying = true
        defer { owner.applying = false }
        owner.grid = self
        if previous.items.map(\.id) != items.map(\.id) {
            collection.reloadData()
        } else if previous.items != items || previous.favorites != favorites {
            for case let tile as AppTile in collection.visibleItems() {
                guard let path = collection.indexPath(for: tile), items.indices.contains(path.item) else { continue }
                tile.configure(items[path.item], favorite: favorites.contains(items[path.item].id))
            }
        }
        let paths = Set(items.indices.filter { selected.contains(items[$0].id) }.map { IndexPath(item: $0, section: 0) })
        if collection.selectionIndexPaths != paths { collection.selectionIndexPaths = paths }
    }
}
