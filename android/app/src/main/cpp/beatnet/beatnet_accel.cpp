#include "beatnet_accel.h"
#include "beatnet_native.h"
#include <EGL/egl.h>
#include <GLES3/gl31.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <vector>
#ifdef __ANDROID__
#include <android/log.h>
// Only use the types and function signatures; all NNAPI calls are resolved via dlsym.
#define NN_COMPATIBILITY_LIBRARY_BUILD
#include <android/NeuralNetworks.h>
#undef NN_COMPATIBILITY_LIBRARY_BUILD
#include <dlfcn.h>
#define REPORT(...) __android_log_print(ANDROID_LOG_INFO,"BeatNetAccel",__VA_ARGS__)
#else
#include <cstdio>
#define REPORT(...) fprintf(stderr,__VA_ARGS__)
#endif

namespace beatnet {
namespace {
struct Matrix {
  const float *w, *bias;
  int rows, cols;
  size_t inputBytes() const { return sizeof(float)*kFrames*cols; }
  size_t outputBytes() const { return sizeof(float)*kFrames*rows; }
  size_t weightBytes() const { return sizeof(float)*rows*cols; }
};
#ifdef __ANDROID__
// Resolve the API 29 device-only path at runtime. No load dependency for API 24-28.
#define NN_METHODS(F) F(_getDeviceCount) F(_getDevice) F(Device_getType) \
 F(Model_create) F(Model_free) F(Model_addOperand) F(Model_setOperandValue) \
 F(Model_addOperation) F(Model_identifyInputsAndOutputs) F(Model_finish) \
 F(Model_getSupportedOperationsForDevices) F(Compilation_createForDevices) \
 F(Compilation_finish) F(Compilation_free) F(Execution_create) F(Execution_setInput) \
 F(Execution_setOutput) F(Execution_compute) F(Execution_free)
struct Api {
  void* lib = dlopen("libneuralnetworks.so",RTLD_NOW|RTLD_LOCAL);
#define DECL(name) decltype(&ANeuralNetworks##name) name = nullptr;
  NN_METHODS(DECL)
#undef DECL
  bool load() {
    if (!lib) return false;
#define RESOLVE(name) name = reinterpret_cast<decltype(name)>(dlsym(lib,"ANeuralNetworks" #name)); if (!name) return false;
    NN_METHODS(RESOLVE)
#undef RESOLVE
    return true;
  }
};
struct DeviceModel {
  Api& api;
  ANeuralNetworksModel* model = nullptr;
  ANeuralNetworksCompilation* compiled = nullptr;
  explicit DeviceModel(Api& a): api(a) {}
  ~DeviceModel() {
    if (compiled) api.Compilation_free(compiled);
    if (model) api.Model_free(model);
  }
  bool init(const Matrix& m, const ANeuralNetworksDevice* device) {
    const uint32_t r=m.rows,c=m.cols;
    const uint32_t x[]={kFrames,c},w[]={r,c},y[]={kFrames,r};
    const ANeuralNetworksOperandType types[]={
      {ANEURALNETWORKS_TENSOR_FLOAT32,2,x,0,0},{ANEURALNETWORKS_TENSOR_FLOAT32,2,w,0,0},
      {ANEURALNETWORKS_TENSOR_FLOAT32,1,&r,0,0},{ANEURALNETWORKS_INT32,0,nullptr,0,0},
      {ANEURALNETWORKS_TENSOR_FLOAT32,2,y,0,0}};
    if (api.Model_create(&model)) return false;
    for (auto& t:types) if (api.Model_addOperand(model,&t)) return false;
    const int32_t none=ANEURALNETWORKS_FUSED_NONE;
    const uint32_t ins[]={0,1,2,3},out=4;
    bool supported=false;
    return !api.Model_setOperandValue(model,1,m.w,m.weightBytes()) &&
      !api.Model_setOperandValue(model,2,m.bias,r*sizeof(float)) &&
      !api.Model_setOperandValue(model,3,&none,sizeof(none)) &&
      !api.Model_addOperation(model,ANEURALNETWORKS_FULLY_CONNECTED,4,ins,1,&out) &&
      !api.Model_identifyInputsAndOutputs(model,1,ins,1,&out) && !api.Model_finish(model) &&
      !api.Model_getSupportedOperationsForDevices(model,&device,1,&supported) && supported &&
      !api.Compilation_createForDevices(model,&device,1,&compiled) && !api.Compilation_finish(compiled);
  }
  bool run(const Matrix& m,const float* x,float* y) {
    ANeuralNetworksExecution* exec=nullptr;
    if (api.Execution_create(compiled,&exec)) return false;
    bool ok=!api.Execution_setInput(exec,0,nullptr,x,m.inputBytes()) &&
      !api.Execution_setOutput(exec,0,nullptr,y,m.outputBytes()) && !api.Execution_compute(exec);
    api.Execution_free(exec);
    return ok;
  }
};
#endif

// One offscreen context shared by analysis workers, unbound between calls.
class Compute {
  EGLDisplay display=EGL_NO_DISPLAY;
  EGLContext context=EGL_NO_CONTEXT;
  EGLSurface surface=EGL_NO_SURFACE;
  GLuint program=0, buffers[4]={};
  bool init() {
    display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(display,nullptr,nullptr)) return false;
    const EGLint configAttrs[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,EGL_NONE};
    EGLConfig config{};
    EGLint count=0;
    if (!eglChooseConfig(display,configAttrs,&config,1,&count) || count<1) return false;
    const EGLint attrs[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
    context=eglCreateContext(display,config,EGL_NO_CONTEXT,attrs);
    const EGLint size[]={EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};
    surface=eglCreatePbufferSurface(display,config,size);
    return context!=EGL_NO_CONTEXT && surface!=EGL_NO_SURFACE;
  }
  bool build() {
    static const char* src=R"GLSL(#version 310 es
precision highp float;
precision highp int;
layout(local_size_x=8,local_size_y=8) in;
layout(std430,binding=0) readonly buffer X {float x[];};
layout(std430,binding=1) readonly buffer W {float w[];};
layout(std430,binding=2) readonly buffer B {float bias[];};
layout(std430,binding=3) writeonly buffer Y {float y[];};
uniform int rows, cols;
shared float a[8][8], b[8][8];
void main(){
 int i=int(gl_LocalInvocationID.x), j=int(gl_LocalInvocationID.y);
 int r=int(gl_GlobalInvocationID.x), t=int(gl_GlobalInvocationID.y);
 float s=r<rows ? bias[r] : 0.0;
 for(int start=0;start<cols;start+=8){
   a[j][i]=start+i<cols ? x[t*cols+start+i] : 0.0;
   b[i][j]=r<rows && start+j<cols ? w[r*cols+start+j] : 0.0;
   barrier();
   for(int k=0;k<8;k++) s+=a[j][k]*b[i][k];
   barrier();
 }
 if(r<rows) y[t*rows+r]=s;
})GLSL";
    GLuint shader=glCreateShader(GL_COMPUTE_SHADER);
    if (!shader) return false;
    glShaderSource(shader,1,&src,nullptr);
    glCompileShader(shader);
    program=glCreateProgram();
    glAttachShader(program,shader);
    glLinkProgram(program);
    glDeleteShader(shader);
    GLint linked=0;
    glGetProgramiv(program,GL_LINK_STATUS,&linked);
    if (!linked) { glDeleteProgram(program); program=0; return false; }
    glGenBuffers(4,buffers);
    return glGetError()==GL_NO_ERROR;
  }
 public:
  bool run(const Matrix& m,const float* x,float* y) {
    static_assert(kFrames%8==0);
    if (eglGetCurrentContext()!=EGL_NO_CONTEXT) return false;
    if (context==EGL_NO_CONTEXT && !init()) return false;
    if (!eglMakeCurrent(display,surface,surface,context)) return false;
    struct Unbind { EGLDisplay d; ~Unbind(){eglMakeCurrent(d,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);} } unbind{display};
    if (!program && !build()) return false;
    glUseProgram(program);
    glUniform1i(glGetUniformLocation(program,"rows"),m.rows);
    glUniform1i(glGetUniformLocation(program,"cols"),m.cols);
    const void* data[]={x,m.w,m.bias,nullptr};
    const size_t bytes[]={m.inputBytes(),m.weightBytes(),sizeof(float)*m.rows,m.outputBytes()};
    for(int i=0;i<4;i++) {
      glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[i]);
      glBufferData(GL_SHADER_STORAGE_BUFFER,bytes[i],data[i],GL_STREAM_DRAW);
      glBindBufferBase(GL_SHADER_STORAGE_BUFFER,i,buffers[i]);
    }
    if(glGetError()!=GL_NO_ERROR) return false;
    glDispatchCompute((m.rows+7)/8,kFrames/8,1);
    glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
    void* mapped=glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,m.outputBytes(),GL_MAP_READ_BIT);
    if (!mapped) return false;
    std::memcpy(y,mapped,m.outputBytes());
    return glUnmapBuffer(GL_SHADER_STORAGE_BUFFER) && glGetError()==GL_NO_ERROR;
  }
};

bool valid(const Matrix& m,const float* x,const float* y) {
  for(int i=0;i<kFrames*m.rows;i++) if (!std::isfinite(y[i])) return false;
  for(int t:{0,17,401,811,1253,kFrames-1}) for(int r=0;r<m.rows;r++) {
    float sum=m.bias[r];
    for(int k=0;k<m.cols;k++) sum+=x[t*m.cols+k]*m.w[r*m.cols+k];
    if(std::abs(sum-y[t*m.rows+r])>0.0003f*(1+std::abs(sum))) return false;
  }
  return true;
}
struct Route {
  const float* weights;
  bool disabled=false, reported=false;
#ifdef __ANDROID__
  unsigned next=0;
  std::unique_ptr<DeviceModel> model;
#endif
  explicit Route(const float* w):weights(w){}
};
} // namespace

bool Accelerate(const float* x,const float* w,const float* bias,int rows,int cols,float* y) {
  static std::mutex lock;
  static std::vector<Route> routes;
  static Compute gpu;
  std::lock_guard<std::mutex> guard(lock);
  auto found=std::find_if(routes.begin(),routes.end(),[w](const Route& r){return r.weights==w;});
  if(found==routes.end()) { routes.emplace_back(w); found=routes.end()-1; }
  Route& route=*found;
  if(route.disabled) return false;
  Matrix m{w,bias,rows,cols};
#ifdef __ANDROID__
  static Api api;
  static const auto devices=[] {
    std::vector<ANeuralNetworksDevice*> list;
    uint32_t count=0;
    if(api.load() && !api._getDeviceCount(&count)) {
      for(int target : {ANEURALNETWORKS_DEVICE_ACCELERATOR,ANEURALNETWORKS_DEVICE_GPU})
        for(uint32_t i=0;i<count;i++) {
          ANeuralNetworksDevice* device=nullptr;
          int32_t type=0;
          if(!api._getDevice(i,&device) && !api.Device_getType(device,&type) && type==target) list.push_back(device);
        }
    }
    return list;
  }();
  while(route.model || route.next<devices.size()) {
    if(!route.model) {
      auto candidate=std::make_unique<DeviceModel>(api);
      if(!candidate->init(m,devices[route.next++])) continue;
      route.model=std::move(candidate);
    }
    if(route.model->run(m,x,y) && valid(m,x,y)) {
      if(!route.reported) {
        int32_t type=0;
        api.Device_getType(devices[route.next-1],&type);
        REPORT("%dx%d NNAPI %s\n",rows,cols,type==ANEURALNETWORKS_DEVICE_GPU?"GPU":"accelerator");
        route.reported=true;
      }
      return true;
    }
    route.model.reset(); route.reported=false;
  }
#endif
  if(gpu.run(m,x,y) && valid(m,x,y)) {
    if(!route.reported) REPORT("%dx%d GLES compute\n",rows,cols);
    route.reported=true;
    return true;
  }
  route.disabled=true;
  REPORT("%dx%d no verified device, CPU\n",rows,cols);
  return false;
}
} // namespace beatnet
