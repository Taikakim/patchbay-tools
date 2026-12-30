// Owner: GHOST-NOTE (created 2026-12-30)
// The melody model: Orpheus Music Transformer, a plain decoder (pre-norm, rotary positions, GELU) on ggml.
#pragma once

#include <memory>
#include <string>
#include <vector>

class Model {
public:
    /// Loads a GGUF made by tools/convert.py. Throws std::runtime_error with one sentence for the user.
    Model(const std::string& path, int threads);
    ~Model();

    /// The scores of every token to come after `seq`. Only what differs from the last call is computed, so a sequence that
    /// grows token by token, or starts like the one before, is cheap. Valid until the next call.
    const std::vector<float>& logits(const std::vector<int>& seq);

private:
    struct State;
    std::unique_ptr<State> s;
};
