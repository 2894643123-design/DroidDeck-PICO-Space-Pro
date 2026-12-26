#pragma once
#include "pico_osc.h"
#include <string>
#include <string_view>
#include <vector>

namespace ddp {
class LegacyVrcft {
    struct Key { std::string_view name; int i,j; };
    // Official VRCFT v2 Float-only names. Indices refer to native Unified Expression byte order.
    static constexpr Key keys[] {
        {"EyeLeftX",-1,-1}, {"EyeLeftY",-2,-1}, {"EyeRightX",-1,-1}, {"EyeRightY",-2,-1},
        {"EyeLidRight",-3,-1}, {"EyeLidLeft",-4,-1}, {"EyeLid",-5,-1},
        {"EyeSquintRight",14,-1}, {"EyeSquintLeft",15,-1},
        {"BrowLowererRight",20,-1}, {"BrowLowererLeft",21,-1},
        {"BrowInnerUpRight",22,-1}, {"BrowInnerUpLeft",23,-1},
        {"BrowOuterUpRight",24,-1}, {"BrowOuterUpLeft",25,-1},
        {"CheekSquintRight",30,-1}, {"CheekSquintLeft",31,-1},
        {"JawOpen",36,-1}, {"JawX",37,38}, {"MouthClosed",43,-1}
    };
    struct Active { std::string address; Key key; };
    struct Bits {
        std::string stem;
        Key key;
        std::array<std::string,8> bits;
        std::string negative;
        int mask=0;
        bool complete() const {
            const bool signedValue=key.i==-1 || key.i==-2 || key.j>=0;
            return mask>0 && !(mask & (mask+1)) && (signedValue ? !negative.empty() : negative.empty());
        }
    };
    std::vector<Active> active_;
    std::vector<Bits> groups_;
    std::array<std::string,3> status_;
    template<typename Send> static bool bits(const Bits &g,float value,Send send) {
        if (!std::isfinite(value)) return false;
        const auto q=int(std::round(std::clamp(std::abs(value),0.f,1.f)*g.mask));
        bool sent=false;
        if (!g.negative.empty()) sent|=send(Osc::boolean(g.negative.c_str(),q>0 && value<0.f));
        for (int i=0;i<8;++i) if (!g.bits[i].empty())
            sent|=send(Osc::boolean(g.bits[i].c_str(),(q & (1<<i))!=0));
        return sent;
    }
    static bool ascii(std::string_view name) {
        if (name.empty() || name.size()>100 || name.front()=='/' || name.find("//")!=name.npos) return false;
        for (const auto c : name)
            if (!((c>='A' && c<='Z') || (c>='a' && c<='z') || (c>='0' && c<='9') ||
                c=='/' || c=='-' || c=='_' || c=='.')) return false;
        return true;
    }
    static float value(const Expressions &v,int i) { return v[i]/255.f; }
    static float lid(const Expressions &v,int closed,int wide) {
        return (1.f-value(v,closed))*(.75f+.25f*value(v,wide));
    }
    static bool gaze(int i) { return i==-1 || i==-2; }
public:
    void configure(std::string_view names) {
        active_.clear();
        groups_.clear();
        status_={};
        while (!names.empty()) {
            const auto sep=names.find_first_of(" ,;\r\n\t");
            auto name=names.substr(0,sep);
            names=sep==names.npos ? std::string_view{} : names.substr(sep+1);
            // "Bool:" is emitted only for explicitly typed config entries, never inferred by suffix.
            const bool binary=name.substr(0,5)=="Bool:";
            if (binary) name.remove_prefix(5);
            constexpr std::string_view prefix="/avatar/parameters/";
            if (name.substr(0,prefix.size())==prefix) name.remove_prefix(prefix.size());
            if (!ascii(name)) continue;
            const auto slash=name.rfind('/');
            const auto leaf=slash==name.npos ? name : name.substr(slash+1);
            if (binary) {
                constexpr std::string_view flags[]={"EyeTrackingActive","ExpressionTrackingActive","LipTrackingActive"};
                bool recognized=false;
                for (int i=0;i<3;++i) if(leaf==flags[i]) {
                    recognized=true;
                    if(status_[i].empty()) status_[i]=std::string(prefix)+std::string(name);
                }
                if(recognized) continue;
            }
            if (slash==name.npos) continue;
            const auto category=name.substr(0,slash);
            if (category!="v2" && (category.size()<4 || category.substr(category.size()-3)!="/v2")) continue;
            for (const auto &key:keys) {
                if (!binary) {
                    if (key.name!=leaf) continue;
                    bool duplicate=false;
                    for (const auto &a:active_) duplicate|=a.key.name==leaf;
                    if (!duplicate) active_.push_back({std::string(prefix)+std::string(name),key});
                    break;
                }
                if (leaf.substr(0,key.name.size())!=key.name) continue;
                const auto suffix=leaf.substr(key.name.size());
                constexpr std::string_view bitsuffix[]={"1","2","4","8","16","32","64","128"};
                int index=-1;
                for(int i=0;i<8;++i) if(suffix==bitsuffix[i]) index=i;
                if(index<0 && suffix!="Negative") continue;
                const auto stem=std::string(prefix)+std::string(name.substr(0,slash+1))+std::string(key.name);
                auto group=std::find_if(groups_.begin(),groups_.end(),[&](const Bits &g){return g.stem==stem;});
                if(group==groups_.end()) {
                    if (groups_.size()>=32) continue;
                    groups_.push_back({stem,key,{},{},0});
                    group=groups_.end()-1;
                }
                const auto address=std::string(prefix)+std::string(name);
                if(index>=0) { group->bits[index]=address; group->mask|=1<<index; }
                else group->negative=address;
                break;
            }
        }
    }
    template<typename Send> void active(bool eyes,bool face,Send send) const {
        for(int i=0;i<3;++i) if(!status_[i].empty())
            send(Osc::boolean(status_[i].c_str(),i==0?eyes:face));
    }
    size_t size() const {
        size_t n=active_.size();
        for (const auto &g:groups_) if (g.complete()) ++n;
        return n;
    }
    bool hasGaze() const {
        for (const auto &a:active_) if (gaze(a.key.i)) return true;
        for (const auto &g:groups_) if (g.complete() && gaze(g.key.i)) return true;
        return false;
    }
    bool hasLids() const {
        for (const auto &a:active_) if (a.key.i>=-5 && a.key.i<=-3) return true;
        for (const auto &g:groups_) if (g.complete() && g.key.i>=-5 && g.key.i<=-3) return true;
        return false;
    }
    template<typename Send> bool eyes(XrVector3f look,Send send) const {
        bool sent=false;
        for (const auto &a:active_) if (gaze(a.key.i)) {
            const float v=std::clamp(a.key.i==-1?look.x:look.y,-1.f,1.f);
            if (std::isfinite(v)) sent|=send(Osc::scalar(a.address.c_str(),v));
        }
        for (const auto &g:groups_) if (g.complete() && gaze(g.key.i))
            sent|=bits(g,g.key.i==-1?look.x:look.y,send);
        return sent;
    }
    template<typename Send> bool face(const Expressions &v,bool upper,bool lower,Send send) const {
        bool sent=false;
        const auto get=[&](Key key) {
            const int i=key.i,j=key.j;
            if (i==-3) return lid(v,8,16);
            if (i==-4) return lid(v,9,17);
            if (i==-5) return (lid(v,8,16)+lid(v,9,17))*.5f;
            return value(v,i)-(j<0?0.f:value(v,j));
        };
        const auto valid=[&](Key key){return !gaze(key.i) && (key.i<30 ? upper : lower);};
        for (const auto &a:active_) if (valid(a.key)) sent|=send(Osc::scalar(a.address.c_str(),get(a.key)));
        for (const auto &g:groups_) if (g.complete() && valid(g.key)) sent|=bits(g,get(g.key),send);
        return sent;
    }
};
}