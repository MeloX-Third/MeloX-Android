#include "beatnet_native.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <random>
#include <vector>

namespace beatnet {
bool Reference(const float*, float*);
bool NoDevice(const float*, const float*, const float*, int, int, float*) { return false; }
}

int main() {
  using namespace beatnet;
  std::mt19937 gen(12);
  std::uniform_real_distribution<float> dist(0,1);
  std::vector<float> input(kFrames*kFeatures), ref(kFrames*2), out(kFrames*2);
  for(int n=0;n<3;n++) {
    for(auto& v:input) v=n ? dist(gen)*n : 0;
    if(!Reference(input.data(),ref.data()) || !Predict(input.data(),out.data())) return 3;
    float err=0;
    for(size_t i=0;i<ref.size();i++) {
      if(!std::isfinite(out[i])) return 2;
      err=std::max(err,std::abs(out[i]-ref[i]));
    }
    std::printf("max_abs=%g\n",err);
    if(err>0.0005f) return 1;
  }
}
