import SwiftUI
import AVFoundation

// MARK: - InkFrame for iOS & iPadOS
// Full-parity SwiftUI app featuring Library (Comics, Books, Audiobooks, Music)
// and Reddit-style Community (Feed, Clubs, Discover + Trending, Inbox, Emojis, @mentions).

@main
struct InkFrameApp: App {
    @StateObject private var community = CommunityStore(
        baseURL: URL(string: ProcessInfo.processInfo.environment["INKFRAME_COMMUNITY_URL"]
            ?? "https://boutique-bali-eagle-published.trycloudflare.com")!
    )
    @StateObject private var library = LibraryStore()

    var body: some Scene {
        WindowGroup {
            TabView {
                LibraryHomeView()
                    .tabItem { Label("Library", systemImage: "books.vertical.fill") }
                FeedView()
                    .tabItem { Label("Community", systemImage: "flame.fill") }
                ClubsView()
                    .tabItem { Label("Clubs", systemImage: "person.3.fill") }
                DiscoverView()
                    .tabItem { Label("Discover", systemImage: "sparkles") }
                InboxView()
                    .tabItem { Label("Inbox", systemImage: "bell.fill") }
                    .badge(community.unreadCount)
            }
            .tint(Color(red: 0.85, green: 0.23, blue: 0.0)) // Vermilion Coral CommunityStyle
            .environmentObject(community)
            .environmentObject(library)
        }
    }
}

// MARK: - Library (Comics, Books, Audiobooks, Music)

enum MediaCategory: String, CaseIterable, Identifiable {
    case comics = "Comics"
    case books = "Books"
    case audiobooks = "Audiobooks"
    case music = "Music"
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .comics: return "book.pages.fill"
        case .books: return "text.book.closed.fill"
        case .audiobooks: return "headphones"
        case .music: return "music.note"
        }
    }
    var supportedFormats: String {
        switch self {
        case .comics: return "CBZ · CBR · CB7 · CBT · PDF · PNG · JPG · WEBP"
        case .books: return "EPUB · TXT · MD · HTML · FB2 · RTF"
        case .audiobooks: return "MP3 · M4B · M4A · OGG · OPUS · FLAC · WAV"
        case .music: return "MP3 · FLAC · WAV · AAC · OGG · OPUS · MKA"
        }
    }
}

struct LocalMediaItem: Identifiable {
    let id = UUID()
    let title: String
    let format: String
    let category: MediaCategory
}

@MainActor
final class LibraryStore: ObservableObject {
    @Published var items: [LocalMediaItem] = [
        LocalMediaItem(title: "Sample Comic Issue #1", format: "CBZ", category: .comics),
        LocalMediaItem(title: "Alice in Wonderland", format: "EPUB", category: .books),
        LocalMediaItem(title: "Orbital Drift", format: "FB2", category: .books),
        LocalMediaItem(title: "Sample Audio Track", format: "WAV", category: .audiobooks),
    ]
}

struct LibraryHomeView: View {
    @EnvironmentObject var library: LibraryStore
    @State private var selectedCategory: MediaCategory = .comics

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                Picker("Category", selection: $selectedCategory) {
                    ForEach(MediaCategory.allCases) { cat in
                        Text(cat.rawValue).tag(cat)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)

                Text(selectedCategory.supportedFormats)
                    .font(.caption)
                    .foregroundStyle(.secondary)

                List(library.items.filter { $0.category == selectedCategory }) { item in
                    HStack(spacing: 12) {
                        Image(systemName: item.category.icon)
                            .foregroundStyle(.tint)
                            .frame(width: 32, height: 32)
                        VStack(alignment: .leading) {
                            Text(item.title).font(.headline)
                            Text(item.format).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
                .listStyle(.insetGrouped)
            }
            .navigationTitle("InkFrame Library")
        }
    }
}

// MARK: - Community Models & Store

struct CommunityPost: Identifiable, Decodable {
    let id: Int
    let title: String
    let text: String
    let author: String
    let club: String?
    let likes: Int
    let score: Int
    let repliesCount: Int?
    let saved: Bool?
    let emojis: [String: Int]?
}

struct CommunityClub: Identifiable, Decodable {
    let id: Int
    let name: String
    let description: String
    let member: Bool
}

struct InboxItem: Identifiable, Decodable {
    let id: Int
    let title: String
    let detail: String
    let seen: Bool
    let createdAt: String?
}

struct FeedResponse: Decodable { let posts: [CommunityPost]; let csrf: String }
struct ClubsResponse: Decodable { let clubs: [CommunityClub] }
struct DiscoverResponse: Decodable { let trending: [CommunityPost]? }
struct InboxResponse: Decodable { let items: [InboxItem]; let unreadCount: Int? }

@MainActor
final class CommunityStore: ObservableObject {
    let baseURL: URL
    @Published var posts: [CommunityPost] = []
    @Published var clubs: [CommunityClub] = []
    @Published var trending: [CommunityPost] = []
    @Published var inbox: [InboxItem] = []
    @Published var unreadCount: Int = 0

    init(baseURL: URL) { self.baseURL = baseURL }

    func loadFeed() async {
        if let res: FeedResponse = try? await fetch("inkframe/feed") { posts = res.posts }
    }
    func loadClubs() async {
        if let res: ClubsResponse = try? await fetch("inkframe/clubs") { clubs = res.clubs }
    }
    func loadDiscover() async {
        if let res: DiscoverResponse = try? await fetch("inkframe/discover") { trending = res.trending ?? [] }
    }
    func loadInbox() async {
        if let res: InboxResponse = try? await fetch("inkframe/inbox") {
            inbox = res.items; unreadCount = res.unreadCount ?? 0
        }
    }

    private func fetch<T: Decodable>(_ path: String) async throws -> T {
        let (data, _) = try await URLSession.shared.data(from: baseURL.appendingPathComponent(path))
        return try JSONDecoder().decode(T.self, from: data)
    }
}

// MARK: - Community Views

struct FeedView: View {
    @EnvironmentObject var store: CommunityStore
    var body: some View {
        NavigationStack {
            List(store.posts) { post in
                PostCardView(post: post).listRowSeparator(.hidden)
            }
            .listStyle(.plain)
            .navigationTitle("Community")
            .refreshable { await store.loadFeed() }
            .task { await store.loadFeed() }
        }
    }
}

struct PostCardView: View {
    let post: CommunityPost
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 4) {
                if let club = post.club {
                    Text("c/\(club)").font(.caption.bold()).foregroundStyle(.tint)
                    Text("·").foregroundStyle(.secondary)
                }
                Text("u/\(post.author)").font(.caption).foregroundStyle(.secondary)
            }
            Text(post.title).font(.headline)
            Text(post.text).font(.subheadline).foregroundStyle(.secondary).lineLimit(3)
            if let emojis = post.emojis, !emojis.isEmpty {
                HStack(spacing: 6) {
                    ForEach(emojis.sorted(by: { $0.value > $1.value }), id: \.key) { emoji, count in
                        Text("\(emoji) \(count)")
                            .font(.caption.weight(.medium))
                            .padding(.horizontal, 8).padding(.vertical, 4)
                            .background(Color(.tertiarySystemBackground), in: Capsule())
                    }
                }
            }
            Divider()
            HStack(spacing: 16) {
                Label("\(post.score)", systemImage: "arrow.up")
                Label("\(post.repliesCount ?? 0)", systemImage: "bubble.right")
                Spacer()
                Image(systemName: (post.saved ?? false) ? "bookmark.fill" : "bookmark")
            }
            .font(.caption.weight(.medium)).foregroundStyle(.secondary)
        }
        .padding(14)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
    }
}

struct ClubsView: View {
    @EnvironmentObject var store: CommunityStore
    var body: some View {
        NavigationStack {
            List(store.clubs) { club in
                VStack(alignment: .leading, spacing: 4) {
                    Text("c/\(club.name)").font(.headline)
                    Text(club.description).font(.subheadline).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Clubs")
            .task { await store.loadClubs() }
        }
    }
}

struct DiscoverView: View {
    @EnvironmentObject var store: CommunityStore
    var body: some View {
        NavigationStack {
            List {
                Section("Trending discussions") {
                    ForEach(store.trending) { post in PostCardView(post: post) }
                }
            }
            .navigationTitle("Discover")
            .task { await store.loadDiscover() }
        }
    }
}

struct InboxView: View {
    @EnvironmentObject var store: CommunityStore
    var body: some View {
        NavigationStack {
            List(store.inbox) { item in
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.title).font(.headline)
                    Text(item.detail + (item.seen ? "" : " · Unread"))
                        .font(.subheadline)
                        .foregroundStyle(item.seen ? .secondary : .tint)
                }
            }
            .navigationTitle("Inbox")
            .task { await store.loadInbox() }
        }
    }
}
