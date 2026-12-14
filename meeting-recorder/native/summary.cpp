#include "llama.h"
#include <jni.h>
#include <string>
#include <memory>
#include <vector>
#include <algorithm>
using namespace std;
static string run(const char *path,string prompt){
    static const bool init=[](){llama_backend_init();return true;}();
    unique_ptr<llama_model,decltype(&llama_model_free)> model(
        llama_model_load_from_file(path,llama_model_default_params()),llama_model_free);
    if(!model)return {};
    auto v=llama_model_get_vocab(model.get());
    auto p=llama_context_default_params();
    p.n_ctx=4096;p.n_batch=256;p.n_threads=p.n_threads_batch=4;
    unique_ptr<llama_context,decltype(&llama_free)> c(llama_init_from_model(model.get(),p),llama_free);
    if(!c)return {};
    vector<llama_token> ts(4096);
    int n=llama_tokenize(v,prompt.data(),prompt.size(),ts.data(),ts.size(),true,true);
    if(n<=0||n>3800)return {};
    for(int i=0;i<n;i+=256)
        if(llama_decode(c.get(),llama_batch_get_one(ts.data()+i,min(n-i,256))))return {};
    unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sampler(llama_sampler_init_greedy(),llama_sampler_free);
    string out;
    for(int i=0;i<256;i++){
        auto t=llama_sampler_sample(sampler.get(),c.get(),-1);
        if(llama_vocab_is_eog(v,t))return out;
        char b[512];
        int k=llama_token_to_piece(v,t,b,sizeof b,0,false);
        if(k<=0)return {};
        out.append(b,k);
        if(llama_decode(c.get(),llama_batch_get_one(&t,1)))return {};
    }
    return {};
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_kr_woos_minutes_LocalAI_generate(JNIEnv* e,jobject,jstring path,jbyteArray input){
    auto s=e->GetStringUTFChars(path,nullptr);
    string prompt(e->GetArrayLength(input),0),result;
    e->GetByteArrayRegion(input,0,prompt.size(),(jbyte*)prompt.data());
    try{result=run(s,prompt);}catch(...){}
    e->ReleaseStringUTFChars(path,s);
    auto a=e->NewByteArray(result.size());
    if(a)e->SetByteArrayRegion(a,0,result.size(),(jbyte*)result.data());
    return a;
}
#ifdef TEST_MAIN
#include <iostream>
int main(int argc,char** argv){
 string prompt((istreambuf_iterator<char>(cin)),{});
 cout<<run(argv[1],prompt)<<endl;
}
#endif
