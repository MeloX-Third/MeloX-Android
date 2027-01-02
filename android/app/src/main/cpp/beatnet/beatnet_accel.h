#pragma once
namespace beatnet {
// Immutable model weights; destination is untouched by the caller until success.
bool Accelerate(const float* x, const float* w, const float* bias, int rows, int cols, float* y);
}
