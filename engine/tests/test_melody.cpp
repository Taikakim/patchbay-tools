// Owner: GHOST-NOTE (created 2026-12-30)
// The melody rules and the reading of requests, with a stand-in model. With --replay: requests on stdin, takes on stdout, for
// comparing with another version of the same rules.
#include "../src/request.h"

#include <iostream>

namespace {
int failed = 0;

void check(bool ok, const std::string& what) {
    if (!ok) failed++, std::cerr << "FAILED: " << what << std::endl;
}

/// Scores that look random but only depend on the sequence.
const std::vector<float>& stand_in(const std::vector<int>& seq) {
    static std::vector<float> scores(18820);
    const uint64_t base = seq.size() * 1000003ull + (uint64_t) seq.back() * 7919ull;
    for (size_t t = 0; t < scores.size(); t++) {
        uint64_t z = (base + t) * 0x9E3779B97F4A7C15ull;
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
        z ^= z >> 27;
        scores[t] = (float) (z >> 44) / 131072.0f; // 0 to 8
    }
    return scores;
}

std::vector<Note> take(const Request& r, int number = 0) {
    return continue_line(r, number, stand_in, [] { return false; }, [](double) {});
}

Request line(std::vector<int> keys) {
    Request r;
    for (size_t i = 0; i < keys.size(); i++) r.notes.push_back({i * 0.5, 0.5, keys[i], 0.8});
    r.seed = 1;
    r.length = 8;
    return r;
}

const char* GOOD = R"({"id":1,"task":"continue","tempo":120,"notes":[{"start":0,"length":1,"key":60,"velocity":0.8}],"key":null,)"
                   R"("length_beats":8,"takes":1,"variety":50,"max_jump":null,"range":null,"in_key":false,"shape":"free","seed":1)";

std::string with(const std::string& extra) { return std::string(GOOD) + extra + "}"; }

void rules() {
    using Pitches = std::vector<int>;
    const std::set<int> major{0, 2, 4, 5, 7, 9, 11};
    check(allowed_pitches(60, 72, 2, major, 64) == Pitches({62, 64, 65}), "jump and key");
    check(allowed_pitches(60, 72, 1, std::set<int>{0, 7}, 60) == Pitches({60, 67}), "the jump widens rather than staying on one pitch");
    check(allowed_pitches(61, 61, std::nullopt, major, std::nullopt) == Pitches({61}), "the key gives way, the range holds");
    const std::vector<std::pair<double, double>> step{{4, 60}, {6, 70}, {6, 50}, {8, 50}};
    check(guide_height(step, 0) == 60 && guide_height(step, 5) == 65 && guide_height(step, 6) == 50 && guide_height(step, 9) == 50, "guide");

    Request r = line({60, 62, 64, 65});
    const auto notes = take(r);
    check(!notes.empty(), "notes come");
    for (size_t i = 0; i < notes.size(); i++) {
        check(notes[i].start >= 2 && notes[i].start + notes[i].length <= 12 + 1e-9, "inside the length");
        check(notes[i].key >= 55 && notes[i].key <= 72, "inside the range");
        check(std::abs(notes[i].start * 4 - std::round(notes[i].start * 4)) < 1e-9, "on the grid");
        check(i == 0 || notes[i - 1].start + notes[i - 1].length <= notes[i].start + 1e-9, "one note at a time");
    }
    r.guide = {{4, 65}, {8, 80}};
    for (const Note& n : take(r)) check(n.start >= 4 && n.start + n.length <= 8 + 1e-9, "inside the guide's time");
    Request crowd = line({60, 62});
    for (int i = 0; i < 9000; i++) crowd.notes.push_back({i / 200.0, 0.1, 40 + i % 50, 0.8});
    size_t longest = 0;
    const Step measured = [&](const std::vector<int>& seq) -> const std::vector<float>& { return longest = std::max(longest, seq.size()), stand_in(seq); };
    check(!continue_line(crowd, 0, measured, [] { return false; }, [](double) {}).empty() && longest < 5000, "of a crowd, the newest are read");
    const auto same = take(line({60, 62})), again = take(line({60, 62})), other = take(line({60, 62}), 1);
    check(same.size() == again.size() && same[0].start == again[0].start && same.back().key == again.back().key, "a seed repeats");
    check(other.size() != same.size() || other.back().key != same.back().key, "another take differs");
    bool stopped = false;
    try {
        continue_line(r, 0, stand_in, [] { return true; }, [](double) {});
    } catch (const Stopped&) {
        stopped = true;
    }
    check(stopped, "a stopped take ends");
}

void reading() {
    check(parse(with("")).error.is_null() && parse(with("")).request.notes.size() == 1, "a request");
    check(parse(with("")).request.follow == 25 && !parse(with("")).request.progress, "the optional fields");
    check(parse(R"({"cancel": true})").cancel, "a cancel");
    check(parse(with(R"(,"notes":[])")).error["error"] == NO_SELECTION, "nothing selected");
    const Request keyed = parse(with(R"(,"in_key":true,"key":{"root":9,"scale":[0,2,3]})")).request;
    check(keyed.scale == std::set<int>{9, 11, 0}, "the key");
    for (const char* bad :
         {",\"id\":\"2\"", ",\"id\":true", ",\"takes\":0", ",\"takes\":1.5", ",\"takes\":true", ",\"tempo\":0", ",\"tempo\":1e999",
          ",\"length_beats\":-1", ",\"variety\":\"50\"", ",\"seed\":1.5", ",\"in_key\":1", ",\"shape\":\"wavy\"", ",\"shape\":4",
          ",\"max_jump\":2.5", ",\"range\":[60]", ",\"key\":{\"root\":0}", ",\"key\":{\"root\":0,\"scale\":\"major\"}", ",\"key\":5",
          ",\"notes\":[60]", ",\"notes\":[{\"start\":0,\"length\":1,\"key\":60}]", ",\"notes\":{\"a\":1}", ",\"follow\":101",
          ",\"follow\":-1", ",\"follow\":null", ",\"progress\":1", ",\"guide\":[]", ",\"guide\":[[4,60]]", ",\"guide\":[[4,60],[4,61]]",
          ",\"guide\":[[5,60],[4,61]]", ",\"guide\":[[4,60],[8]]", ",\"guide\":[4,8]", ",\"guide\":\"up\"", ",\"guide\":[[0,60],[8,60]]",
          ",\"notes\":[{\"start\":1e18,\"length\":1,\"key\":60,\"velocity\":1}]", ",\"task\":\"sing\"", ",\"task\":3", ",\"notes\":[{\"start\":0,\"length\":1,\"key\":200,\"velocity\":1}]"}) {
        check(parse(with(bad)).error["error"] == UNREADABLE, std::string("refused: ") + bad);
    }
    for (const char* bad : {"", "{", "[]", "null", "{}", "\"continue\"", "\xff\xfe"}) check(!parse(bad).error.is_null(), std::string("refused: ") + bad);
}
} // namespace

int main(int argc, char** argv) {
    if (argc > 1 && std::string(argv[1]) == "--replay") {
        for (std::string text; std::getline(std::cin, text);) {
            const Item item = parse(text);
            json out = item.error;
            if (out.is_null()) {
                out = json::array();
                for (const Note& n : take(item.request)) out.push_back({n.start, n.length, n.key, n.velocity});
            }
            std::cout << out.dump() << "\n";
        }
        return 0;
    }
    rules();
    reading();
    std::cout << (failed ? "failed" : "all passed") << std::endl;
    return failed != 0;
}
