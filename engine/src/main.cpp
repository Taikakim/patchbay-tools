// Owner: GHOST-NOTE (created 2026-12-30)
// The note engine: one JSON request per line on stdin, JSON replies on stdout. The protocol is in ../README.md.
#include "melody.h"
#include "model.h"
#include "request.h"

#include <atomic>
#include <cmath>
#include <condition_variable>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <deque>
#include <fstream>
#include <iostream>
#include <mutex>
#include <string>
#include <thread>
#ifdef _WIN32
#include <fcntl.h>
#include <io.h>
#define NOMINMAX
#include <windows.h>
#else
#include <unistd.h>
#endif

namespace {
constexpr const char* NO_NOTES = "No notes came back; try more variety or a wider range";
constexpr const char* FAILED = "Generating failed (see the engine log)";

/// Never the C++ library's own buffer: a reply is out when this returns. If the reader is gone, so is the reason to run.
void write(const json& reply) {
    const std::string line = reply.dump(-1, ' ', false, json::error_handler_t::replace) + "\n";
    if (fwrite(line.data(), 1, line.size(), stdout) != line.size() || fflush(stdout) != 0) _exit(0);
}

/// What stdin has brought and nobody has answered yet.
class Inbox {
public:
    void read() {
        for (std::string line; std::getline(std::cin, line);) put(parse(line));
        Item end;
        end.end = true;
        put(std::move(end));
    }
    Item next() {
        std::unique_lock<std::mutex> hold(lock_);
        came_.wait(hold, [this] { return !items_.empty(); });
        Item item = std::move(items_.front());
        items_.pop_front();
        if (supersedes(item)) newer_--;
        return item;
    }
    /// A newer request or a cancel is waiting. Lines that can't be used supersede nothing.
    bool newer() const { return newer_ > 0; }

private:
    static bool supersedes(const Item& i) { return !i.end && i.error.is_null(); }
    void put(Item item) {
        const std::lock_guard<std::mutex> hold(lock_);
        if (supersedes(item)) newer_++;
        items_.push_back(std::move(item));
        came_.notify_one();
    }
    std::mutex lock_;
    std::condition_variable came_;
    std::deque<Item> items_;
    std::atomic<int> newer_{0};
};

void answer(const Request& r, const Step& step, const std::function<bool()>& newer) {
    try {
        for (int take = 0; take < r.takes && !newer(); take++) {
            const std::vector<Note> notes = continue_line(r, take, step, newer, [&](double part) {
                if (r.progress && !newer()) {
                    write({{"id", r.id}, {"take", take}, {"takes", r.takes}, {"progress", std::round(part * 1000) / 1000}});
                }
            });
            if (newer()) return;
            json reply = {{"id", r.id}, {"take", take}, {"takes", r.takes}};
            if (notes.empty()) reply["error"] = NO_NOTES;
            for (const Note& n : notes) {
                reply["notes"].push_back({{"start", n.start}, {"length", n.length}, {"key", n.key}, {"velocity", n.velocity}});
            }
            write(reply);
        }
    } catch (const Stopped&) {
    } catch (const std::exception& e) { // one sentence for the user, the rest in the log
        std::cerr << "request " << r.id << ": " << e.what() << std::endl;
        write({{"id", r.id}, {"error", FAILED}});
    }
}

/// For the comparison with the original: each line is a list of tokens, each reply the scores after them, as raw floats.
int scores(Model& model) {
    for (std::string line; std::getline(std::cin, line);) {
        const std::vector<float>& s = model.logits(json::parse(line).get<std::vector<int>>());
        if (fwrite(s.data(), sizeof(float), s.size(), stdout) != s.size()) return 1;
        fflush(stdout);
    }
    return 0;
}

/// Bitwig comes first, for the processor and, by the kernel's own choice of what to end, when memory runs out.
void give_way() {
#ifdef _WIN32
    if (!SetPriorityClass(GetCurrentProcess(), BELOW_NORMAL_PRIORITY_CLASS)) std::cerr << "running at normal priority" << std::endl;
#else
    if (nice(10) == -1) std::cerr << "running at normal priority" << std::endl;
    std::ofstream("/proc/self/oom_score_adj") << 1000;
#endif
}
} // namespace

int main(int argc, char** argv) {
    std::string path;
    int threads = std::max(1, std::min(8, (int) std::thread::hardware_concurrency() / 2));
    bool raw = false, usable = true;
    for (int i = 1; i < argc; i++) {
        const std::string arg = argv[i];
        if (arg == "--model" && i + 1 < argc) path = argv[++i];
        else if (arg == "--threads" && i + 1 < argc) threads = std::atoi(argv[++i]);
        else if (arg == "--scores") raw = true;
        else usable = false;
    }
    if (!usable || path.empty() || threads < 1 || threads > 256) {
        std::cerr << "usage: melody-engine --model FILE.gguf [--threads N]" << std::endl;
        return 2;
    }
#ifdef _WIN32
    _setmode(_fileno(stdin), _O_BINARY);
    _setmode(_fileno(stdout), _O_BINARY);
#else
    std::signal(SIGPIPE, SIG_IGN);
#endif
    give_way();
    try {
        Model model(path, threads);
        if (raw) return scores(model);
        write({{"ready", true}});
        Inbox inbox;
        std::thread reader([&] { inbox.read(); });
        model.pause = [&] {
            if (inbox.newer()) throw Stopped{};
        };
        const Step step = [&](const std::vector<int>& seq) -> const std::vector<float>& { return model.logits(seq); };
        for (Item item = inbox.next(); !item.end; item = inbox.next()) {
            if (!item.error.is_null()) write(item.error);
            else if (!item.cancel) answer(item.request, step, [&] { return inbox.newer(); });
        }
        reader.join();
    } catch (const std::exception& e) {
        std::cerr << "melody-engine: " << e.what() << std::endl;
        return 1;
    }
    return 0;
}
