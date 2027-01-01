#include "physicvbo.h"

#include <algorithm>

#include "graphics/mesh/submesh/packedmesh.h"
#include "collisionworld.h"

PhysicVbo::PhysicVbo(PackedMesh&& packed)
  :PhysicVbo(packed.vertices, packed.lod0Vertices>0 ? packed.lod0Vertices : packed.vertices.size()) {
  for(auto& i:packed.subMeshes)
    if(!i.material.disable_collision)
      addIndex(packed.indices,i.iboOffset,i.iboLength,i.material.group);
  shrinkToFit();
  }

PhysicVbo::PhysicVbo(const std::vector<Vertex>& v, size_t count)
  :vStorage(count), vert(vStorage) {
  for(size_t i=0;i<count;++i){
    vStorage[i] = CollisionWorld::toMeters(Tempest::Vec3(v[i].pos[0],v[i].pos[1],v[i].pos[2]));
    }
  }

PhysicVbo::PhysicVbo(const std::vector<btVector3>* v)
  :vert(*v) {
  }

void PhysicVbo::addIndex(const std::vector<uint32_t>& index, size_t iboOff, size_t iboLen, zenkit::MaterialGroup material) {
  addIndex(index,iboOff,iboLen,material,nullptr);
  }

void PhysicVbo::addIndex(const std::vector<uint32_t>& index, size_t iboOff, size_t iboLen, zenkit::MaterialGroup material,
                         const char* sector) {
  if(iboLen==0)
    return;

  size_t off = id.size();

  id.resize(off+iboLen);
  for(size_t i=0; i<iboLen; i+=3){
    id[off+i+0] = index[iboOff+i+0];
    id[off+i+1] = index[iboOff+i+2];
    id[off+i+2] = index[iboOff+i+1];
    }

  addSegment(off,material,sector);
  adjustMesh();
  }

void PhysicVbo::addSegment(size_t offset, zenkit::MaterialGroup material, const char* sector) {
  Segment sgm;
  sgm.off    = offset;
  sgm.mat    = material;
  sgm.sector = sector;
  segments.push_back(sgm);

  // The compressed tree of Bullet addresses only 16 parts and the full one is four times larger, so all segments are one part.
  if(m_indexedMeshes.size()==0) {
    btIndexedMesh mesh = {};
    mesh.m_numVertices         = int32_t(vert.size());
    mesh.m_indexType           = PHY_INTEGER;
    mesh.m_triangleIndexStride = 3 * sizeof(id[0]);
    mesh.m_vertexBase          = reinterpret_cast<const uint8_t*>(&vert[0]);
    mesh.m_vertexStride        = sizeof(btVector3);
    m_indexedMeshes.push_back(mesh);
    }
  m_indexedMeshes[0].m_numTriangles = int(id.size() / 3);
  }

size_t PhysicVbo::segment(int triangle) const {
  if(triangle < 0)
    return segments.size();
  const size_t at   = size_t(triangle) * 3;
  const auto   next = std::upper_bound(segments.begin(), segments.end(), at, [](size_t at, const Segment& s) { return at < s.off; });
  return size_t(next - segments.begin()) - 1;
  }

zenkit::MaterialGroup PhysicVbo::materialId(int triangle) const {
  const size_t id = segment(triangle);
  if(id < segments.size())
    return segments[id].mat;
  return zenkit::MaterialGroup::UNDEFINED;
  }

const char* PhysicVbo::sectorName(int triangle) const {
  const size_t id = segment(triangle);
  if(id < segments.size())
    return segments[id].sector;
  return nullptr;
  }

bool PhysicVbo::isEmpty() const {
  return segments.size()==0;
  }

size_t PhysicVbo::byteSize() const {
  return sizeof(*this) + vStorage.capacity()*sizeof(btVector3) + id.capacity()*sizeof(uint32_t) +
         segments.capacity()*sizeof(Segment) + size_t(m_indexedMeshes.capacity())*sizeof(btIndexedMesh);
  }

void PhysicVbo::adjustMesh() {
  if(m_indexedMeshes.size() > 0)
    m_indexedMeshes[0].m_triangleIndexBase = reinterpret_cast<const uint8_t*>(id.data());
  }

void PhysicVbo::shrinkToFit() {
  id.shrink_to_fit();
  segments.shrink_to_fit();
  adjustMesh();
  }

std::string_view PhysicVbo::validateSectorName(std::string_view name) const {
  if(name.empty())
    return "";
  for(auto& i:segments)
    if(name==i.sector)
      return i.sector;
  return "";
  }
