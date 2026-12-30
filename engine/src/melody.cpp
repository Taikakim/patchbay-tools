// Owner: GHOST-NOTE (created 2026-12-30)
// The model writes in steps of 16 ms. A sequence is: BOS, then per note [wait since the note before] [instrument and pitch]
// [duration and loudness]. Waits are tokens 0-255, pitches 256-16767, durations 16768-18815.
#include "melody.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <limits>
#include <map>
#include <numeric>
#include <stdexcept>

namespace {
constexpr int BOS = 18816, WAITS = 256, PITCHES = 256, DURATIONS = 16768, LAST_DURATION = 18816;
constexpr int LEAD = PITCHES + 128 * 81;  // a synth lead, pitch 0
constexpr int LOUDNESS = 5;               // of 0-7, as the model was trained to expect of a lead
constexpr double READ_BEATS = 64;         // how far back the line is read
constexpr size_t READ_NOTES = 1300;       // and at most this many notes, about 4 seconds of reading
constexpr double TOP_P = 0.95;            // the unlikeliest 5 % are never taken
constexpr int GRIDS[] = {4, 3, 6, 8};     // lines per beat: 16ths, 8th and 16th triplets, 32nds
constexpr int TRIES = 4;                  // a nearly empty take is made again
constexpr long long LONGEST = 1'000'000;  // steps, over 4 hours: beyond this a request is a mistake

/// Python's round(): halves go to the even number.
double even(double x) { return std::nearbyint(x); }

int units(double beats, double tempo) {
    const double steps = even(beats * 60000 / tempo / 16);
    if (!(std::abs(steps) < LONGEST)) throw std::runtime_error("the notes are too far apart");
    return (int) steps;
}

/// Small, fast and the same everywhere (splitmix64), so that a seed gives the same melody on every machine.
struct Dice {
    uint64_t state;
    double roll() { // 0 up to 1
        uint64_t z = (state += 0x9E3779B97F4A7C15ull);
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
        return (double) ((z ^ (z >> 31)) >> 11) * 0x1.0p-53;
    }
};

struct Choice {
    int token;
    double score;
};

/// Draws one of the choices by its score, leaving out the unlikeliest.
int draw(std::vector<Choice>& choices, Dice& dice) {
    std::stable_sort(choices.begin(), choices.end(), [](const Choice& a, const Choice& b) { return a.score > b.score; });
    if (choices.empty() || !std::isfinite(choices[0].score)) throw std::runtime_error("the model gave no usable answer");
    const double top = choices[0].score;
    double sum = 0;
    for (Choice& c : choices) sum += c.score = std::exp(c.score - top);
    double kept = 0;
    size_t n = 0;
    while (n < choices.size() && kept <= TOP_P * sum) kept += choices[n++].score;
    double left = dice.roll() * kept;
    for (size_t i = 0; i < n; i++) {
        if ((left -= choices[i].score) < 0) return choices[i].token;
    }
    return choices[n - 1].token;
}

/// The pitch a shape asks for at place 0 to 1 through the new part: from `first` to the edge of the range; an arch, and back.
std::optional<double> shape_height(const std::string& shape, int low, int high, double place, int first) {
    if (shape == "free") return std::nullopt;
    const double way = shape == "arch" ? 1 - std::abs(2 * place - 1) : place;
    return first + ((shape == "fall" ? low : high) - first) * way;
}

/// The line as the model reads it, and its last onset in steps from t0.
std::pair<std::vector<int>, int> prompt(const std::vector<Note>& notes, double t0, double tempo) {
    std::map<int, std::set<std::pair<int, int>>> by; // onset -> {-pitch, duration}
    for (const Note& n : notes) {
        by[units(n.start - t0, tempo)].insert({-n.key, std::max(1, std::min(255, units(n.length, tempo)))});
    }
    std::vector<int> seq{BOS};
    int t = 0;
    for (const auto& [onset, chord] : by) {
        for (; onset - t > 255; t += 255) seq.push_back(255);
        seq.push_back(onset - t);
        t = onset;
        for (const auto& [pitch, duration] : chord) {
            seq.push_back(LEAD - pitch);
            seq.push_back(DURATIONS + 8 * duration + LOUDNESS);
        }
    }
    return {seq, t};
}

/// The first of GRIDS that all notes start on, or 0: played freely. On a line means within half a step.
int grid_of(const std::vector<Note>& notes, double tempo) {
    const double near = tempo * 8 / 60000;
    for (int g : GRIDS) {
        if (std::all_of(notes.begin(), notes.end(), [&](const Note& n) { return std::abs(n.start - even(n.start * g) / g) <= near; })) return g;
    }
    return 0;
}

double median_velocity(const std::vector<Note>& notes) {
    std::vector<double> v;
    for (const Note& n : notes) v.push_back(n.velocity);
    std::sort(v.begin(), v.end());
    const size_t half = v.size() / 2;
    return v.size() % 2 ? v[half] : (v[half - 1] + v[half]) / 2;
}
} // namespace

/// Ascending. If none fits, or only `previous` again, the jump limit widens a semitone at a time; if that doesn't help, the
/// key is dropped. The range always holds.
std::vector<int> allowed_pitches(int low, int high, std::optional<int> max_jump, const std::optional<std::set<int>>& scale,
                                 std::optional<int> previous) {
    std::vector<int> near;
    for (bool keyed : {true, false}) {
        for (int jump = previous && max_jump ? *max_jump : 128; jump <= 128; jump++) {
            near.clear();
            for (int p = std::max(0, low); p <= std::min(127, high); p++) {
                if ((!keyed || !scale || scale->count(p % 12)) && (!previous || std::abs(p - *previous) <= jump)) near.push_back(p);
            }
            if (!near.empty() && !(previous && near.size() == 1 && near[0] == *previous)) return near;
        }
    }
    return near;
}

/// Straight between the points, level before and after them. At a step, two points on one beat, the later one counts.
double guide_height(const std::vector<std::pair<double, double>>& points, double beat) {
    if (beat < points.front().first) return points.front().second;
    for (size_t i = 0; i + 1 < points.size(); i++) {
        const auto [a, p] = points[i];
        const auto [b, q] = points[i + 1];
        if (a <= beat && beat < b) return p + (q - p) * (beat - a) / (b - a);
    }
    return points.back().second;
}

std::vector<Note> continue_line(const Request& r, int take, const Step& step, const std::function<bool()>& stopped,
                                const std::function<void(double)>& tell) {
    const double tempo = r.tempo;
    const bool guided = !r.guide.empty();
    int low = 127, high = 0;
    for (const Note& n : r.notes) {
        low = std::min(low, n.key - 5);
        high = std::max(high, n.key + 7);
    }
    if (r.range) std::tie(low, high) = *r.range;
    for (const auto& [beat, pitch] : r.guide) { // wide enough to reach all of it
        low = (int) std::min<double>(low, std::floor(std::max(0.0, pitch)));
        high = (int) std::max<double>(high, std::ceil(std::min(127.0, pitch)));
    }
    low = std::clamp(low, 0, 127);
    high = std::clamp(high, 0, 127);
    if (low > high) throw std::runtime_error("the range is empty");

    double join = -std::numeric_limits<double>::infinity(); // the end of the last sounding note
    for (const Note& n : r.notes) join = std::max(join, n.start + n.length);
    std::vector<Note> read;
    for (const Note& n : r.notes) {
        if (n.start + n.length > join - READ_BEATS) read.push_back(n);
    }
    if (read.empty()) throw std::runtime_error("the notes are too far apart");
    if (read.size() > READ_NOTES) { // the newest ones, chords whole
        std::vector<double> starts;
        for (const Note& n : read) starts.push_back(n.start);
        const auto oldest = starts.end() - READ_NOTES;
        std::nth_element(starts.begin(), oldest, starts.end());
        const double from = *oldest;
        read.erase(std::remove_if(read.begin(), read.end(), [&](const Note& n) { return n.start < from; }), read.end());
    }
    const auto earlier = [](const Note& a, const Note& b) { return a.start < b.start; };
    const double t0 = std::min_element(read.begin(), read.end(), earlier)->start;
    const double latest = std::max_element(read.begin(), read.end(), earlier)->start;
    const auto [line, last_onset] = prompt(read, t0, tempo);

    // Whole steps don't hit the grid (a 16th at 145 bpm is 6.47), so times are kept as steps from t0, the count the model
    // reads, and every new onset is moved to the step nearest to a grid line. Added up, the error would grow.
    const int grid = grid_of(r.notes, tempo);
    const double after_latest = grid ? even(latest * grid) + 1 : 0;
    double first_line = 0, begin = join, end, length = r.length;
    if (grid) { // the line nearest to the join: a last note may end late, the downbeat is still allowed
        first_line = std::max(std::floor(join * grid + 0.5), after_latest);
        begin = first_line / grid;
    }
    if (guided) { // exactly its time, with no rounding to a bar line
        begin = r.guide.front().first;
        end = r.guide.back().first;
        length = end - begin;
        if (grid) {
            first_line = std::max(std::ceil(begin * grid - 1e-6), after_latest);
            begin = std::max(begin, first_line / grid); // the wait is counted to here
        }
    } else {
        const double bar = 4 * std::floor(begin / 4 + 0.5); // a short last note may end well before the bar line
        end = (std::abs(bar - begin) <= 1 ? bar : begin) + length;
    }
    const int first = units(begin - t0, tempo), stop = units(end - t0, tempo) - first;
    const int min_gap = std::max(1, units(0.125, tempo));
    const double unit = tempo * 16 / 60000; // beats per step
    const auto line_at = [&](int steps) { return even((t0 + steps * unit) * grid); };
    // The gap from step `now` to the grid line nearest to now + gap, but after the last note and not before the beginning.
    const auto to_grid = [&](int now, int gap) {
        const double to = std::max({first_line, line_at(now) + 1, line_at(now + gap)});
        return std::max(1, std::min(255, units(to / grid - t0, tempo) - now));
    };

    int top = 0;
    for (const Note& n : read) {
        if (units(n.start - t0, tempo) == last_onset) top = std::max(top, n.key);
    }
    const double heat = 0.45 + 0.01 * r.variety; // 0.95 in the middle
    const double pull = r.follow / 100;          // per semitone from the asked height
    const double velocity = median_velocity(r.notes);

    tell(0);
    std::vector<Note> best;
    for (int attempt = 0; attempt < TRIES; attempt++) {
        Dice dice{(uint64_t) (r.seed * 1000 + take + attempt * 100000)};
        std::vector<int> seq = line;
        std::vector<Choice> choices;
        double told = 0;
        const auto choose = [&](auto&& offer) { // offer(add): add(token, bias) for everything that may come next
            if (stopped()) throw Stopped{};
            const std::vector<float>& scores = step(seq);
            choices.clear();
            offer([&](int token, double bias) { choices.push_back({token, scores[token] / heat + bias}); });
            return draw(choices, dice);
        };

        struct Raw {
            int at, duration, pitch;
        };
        std::vector<Raw> raw;
        int now = last_onset - first; // in steps from `first`; below 0 there are no new notes yet
        std::optional<int> previous = top;
        while (now < stop - min_gap) {
            for (; -now > 255; now += 255) seq.push_back(255);
            int gap = choose([&](auto&& add) {
                for (int t = std::max(min_gap, -now); t < WAITS; t++) add(t, 0.0);
            });
            if (grid) gap = to_grid(first + now, gap);
            if (now + gap >= stop) break;
            now += gap;
            seq.push_back(gap);
            const int pitch = choose([&](auto&& add) {
                const double place = std::clamp(now * unit / length, 0.0, 1.0);
                const std::optional<double> height = guided ? guide_height(r.guide, t0 + (first + now) * unit)
                                                            : shape_height(r.shape, low, high, place, top);
                for (int p : allowed_pitches(low, high, r.max_jump, r.scale, previous)) {
                    add(LEAD + p, height ? -pull * std::abs(p - *height) : 0.0);
                }
            }) - LEAD;
            const double part = std::min(1.0, now * unit / length);
            if (part >= told + 0.02) tell(told = part);
            previous = pitch;
            seq.push_back(LEAD + pitch);
            const int duration = choose([&](auto&& add) {
                for (int t = DURATIONS + 8; t < LAST_DURATION; t++) add(t, 0.0);
            });
            seq.push_back(duration);
            raw.push_back({now, (duration - DURATIONS) / 8, pitch});
        }

        std::vector<Note> notes;
        const auto beat = [&](const Raw& n) { return grid ? line_at(first + n.at) / grid : std::max(begin, t0 + (first + n.at) * unit); };
        for (size_t i = 0; i < raw.size(); i++) {
            const double start = beat(raw[i]);
            double sounds = raw[i].duration * unit;
            if (i + 1 < raw.size()) sounds = std::min(sounds, beat(raw[i + 1]) - start); // one note at a time
            if (end - start >= unit) notes.push_back({start, std::min(sounds, end - start), raw[i].pitch, velocity});
        }
        if (notes.size() > best.size()) best = std::move(notes);
        if (best.size() >= (length < 4 ? 1u : 4u)) break;
    }
    return best;
}
